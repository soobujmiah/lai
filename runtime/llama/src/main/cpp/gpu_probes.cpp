// GPU qualification probes (issue #17, steps 1-3) — diagnostic only.
//
// Two entry points, both callable ONLY from Developer-Mode diagnostics UI
// (explicit user tap; never at startup, never on the inference path):
//   probeKgsl()   — open("/dev/kgsl-3d0") + fstat + read-only
//                   KGSL_IOCTL_DEVICE_GETPROPERTY queries, as JSON.
//   probeOpenCl() — dlopen() the vendor OpenCL library, enumerate
//                   platforms/GPU devices, then a 4 KiB buffer
//                   write/read-back compute sanity check, as JSON.
//
// Evidence policy (docs/device-results/): AVAILABLE -> SUPPORTED -> ACTIVE ->
// MEASURED. A successful probe here is at most SUPPORTED evidence for the
// *probe path*; it never activates a llama.cpp backend. Known device risk:
// on the Redmi Turbo 4 Pro, ggml-opencl registration previously hung inside
// clGetPlatformIDs() (static ICD loader path). This probe uses the dlopen
// vendor-library path instead and runs only on explicit request; if it ever
// hangs, restarting the app recovers — CPU inference is unaffected because
// nothing calls these functions implicitly.
#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>

#include <fcntl.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/sysmacros.h>
#include <unistd.h>

#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace {

constexpr const char* kTag = "LAI-GPU-Probe";

std::string json_escape(const std::string& input, size_t max_len = 512) {
    std::string out;
    const size_t limit = input.size() < max_len ? input.size() : max_len;
    for (size_t i = 0; i < limit; ++i) {
        const unsigned char c = static_cast<unsigned char>(input[i]);
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20U) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
        }
    }
    if (input.size() > max_len) out += "...";
    return out;
}

// ---------------------------------------------------------------------------
// KGSL probe
// ---------------------------------------------------------------------------
// ABI from the kernel msm headers (drivers/gpu/msm/kgsl_ioctl.h, kgsl.h):
//   IOCTL_KGSL_DEVICE_GETPROPERTY _IOWR(0, 0x0b, struct kgsl_device_getproperty)
//   KGSL_PROP_DEVICE_VERSION 0x0, KGSL_PROP_DEVICE_NAME 0x1,
//   KGSL_PROP_DEVICE_VENDOR 0x2, KGSL_PROP_MEMORY_FREE 0x3,
//   KGSL_PROP_MEMORY_USED 0x4.
// If a number differs on this kernel the ioctl simply fails and the errno is
// recorded — the open/fstat evidence remains valid either way.
struct KgslDeviceGetProperty {
    uint32_t type;
    uint32_t reserved;
    void* value;
    uint64_t size_bytes;
};
#define LAI_KGSL_IOCTL_DEVICE_GETPROPERTY _IOWR(0, 0x0b, KgslDeviceGetProperty)

bool kgsl_get_property(int fd, uint32_t type, void* buffer, uint64_t size) {
    KgslDeviceGetProperty prop{};
    prop.type = type;
    prop.value = buffer;
    prop.size_bytes = size;
    return ioctl(fd, LAI_KGSL_IOCTL_DEVICE_GETPROPERTY, &prop) == 0;
}

std::string probe_kgsl() {
    const char* path = "/dev/kgsl-3d0";
    int fd = open(path, O_RDWR);
    const char* open_mode = "rdwr";
    if (fd < 0) {
        open_mode = "readonly";
        fd = open(path, O_RDONLY);
    }
    if (fd < 0) {
        const int err = errno;
        __android_log_print(ANDROID_LOG_WARN, kTag, "KGSL open failed errno=%d", err);
        return "{\"probe\":\"kgsl\",\"path\":\"" + std::string(path) +
               "\",\"status\":\"OPEN_FAILED\",\"errno\":" + std::to_string(err) + "}";
    }

    struct stat st {};
    const bool have_stat = fstat(fd, &st) == 0;
    char mode_buf[16];
    if (have_stat) {
        std::snprintf(mode_buf, sizeof(mode_buf), "%o", st.st_mode);
    } else {
        std::snprintf(mode_buf, sizeof(mode_buf), "unknown");
    }

    uint32_t version = 0;
    char name[128] = {};
    char vendor[128] = {};
    uint64_t mem_free = 0;
    uint64_t mem_used = 0;
    const bool ok_version = kgsl_get_property(fd, 0x0, &version, sizeof(version));
    const bool ok_name = kgsl_get_property(fd, 0x1, name, sizeof(name) - 1);
    const bool ok_vendor = kgsl_get_property(fd, 0x2, vendor, sizeof(vendor) - 1);
    const bool ok_free = kgsl_get_property(fd, 0x3, &mem_free, sizeof(mem_free));
    const bool ok_used = kgsl_get_property(fd, 0x4, &mem_used, sizeof(mem_used));
    const int ioctl_errno = errno;
    close(fd);

    __android_log_print(
        ANDROID_LOG_INFO, kTag,
        "KGSL open=%s mode=%s uid=%u gid=%u version_ok=%d name_ok=%d vendor_ok=%d",
        open_mode, mode_buf, have_stat ? static_cast<unsigned>(st.st_uid) : 0U,
        have_stat ? static_cast<unsigned>(st.st_gid) : 0U, ok_version, ok_name, ok_vendor);

    std::string json = "{\"probe\":\"kgsl\",\"path\":\"";
    json += path;
    json += "\",\"status\":\"OPEN_OK\",\"open\":\"";
    json += open_mode;
    json += "\",\"mode\":\"";
    json += mode_buf;
    json += "\"";
    if (have_stat) {
        json += ",\"uid\":" + std::to_string(st.st_uid);
        json += ",\"gid\":" + std::to_string(st.st_gid);
        json += ",\"rdevMajor\":" + std::to_string(major(st.st_rdev));
        json += ",\"rdevMinor\":" + std::to_string(minor(st.st_rdev));
    }
    json += ",\"properties\":{";
    json += "\"deviceVersion\":" + std::string(ok_version ? std::to_string(version) : "null");
    json += ",\"deviceName\":\"" + std::string(ok_name ? json_escape(name) : "") + "\"";
    json += ",\"deviceVendor\":\"" + std::string(ok_vendor ? json_escape(vendor) : "") + "\"";
    json += ",\"memoryFreeBytes\":" + std::string(ok_free ? std::to_string(mem_free) : "null");
    json += ",\"memoryUsedBytes\":" + std::string(ok_used ? std::to_string(mem_used) : "null");
    json += "},\"propertyIoctlsOk\":";
    json += (ok_version && ok_name && ok_vendor) ? "true" : "false";
    json += ",\"lastErrno\":" + std::to_string(ioctl_errno);
    json += "}";
    return json;
}

// ---------------------------------------------------------------------------
// OpenCL probe (dlopen vendor library; no ggml, no static ICD loader)
// ---------------------------------------------------------------------------
using cl_int = int32_t;
using cl_uint = uint32_t;
using cl_platform_id = void*;
using cl_device_id = void*;
using cl_context = void*;
using cl_command_queue = void*;
using cl_mem = void*;
using cl_bitfield = uint64_t;
using cl_device_type = cl_bitfield;
using cl_mem_flags = cl_bitfield;

constexpr cl_int CL_SUCCESS = 0;
constexpr cl_device_type CL_DEVICE_TYPE_GPU = (1u << 2);
constexpr cl_uint CL_PLATFORM_NAME = 0x0902;
constexpr cl_uint CL_DEVICE_NAME = 0x102B;
constexpr cl_uint CL_DEVICE_VENDOR = 0x102C;
constexpr cl_uint CL_DEVICE_VERSION = 0x102F;
constexpr cl_uint CL_DRIVER_VERSION = 0x102D;
constexpr cl_uint CL_DEVICE_EXTENSIONS = 0x1030;
constexpr cl_uint CL_TRUE = 1;
constexpr cl_mem_flags CL_MEM_READ_WRITE = (1ull << 0);
constexpr cl_mem_flags CL_MEM_COPY_HOST_PTR = (1ull << 5);

using FnGetPlatformIDs = cl_int (*)(cl_uint, cl_platform_id*, cl_uint*);
using FnGetPlatformInfo = cl_int (*)(cl_platform_id, cl_uint, size_t, void*, size_t*);
using FnGetDeviceIDs = cl_int (*)(cl_platform_id, cl_device_type, cl_uint, cl_device_id*, cl_uint*);
using FnGetDeviceInfo = cl_int (*)(cl_device_id, cl_uint, size_t, void*, size_t*);
using FnCreateContext = cl_context (*)(const void*, cl_uint, const cl_device_id*, void*, void*, cl_int*);
using FnReleaseContext = cl_int (*)(cl_context);
using FnCreateCommandQueue = cl_command_queue (*)(cl_context, cl_device_id, cl_bitfield, cl_int*);
using FnReleaseCommandQueue = cl_int (*)(cl_command_queue);
using FnCreateBuffer = cl_mem (*)(cl_context, cl_mem_flags, size_t, const void*, cl_int*);
using FnReleaseMemObject = cl_int (*)(cl_mem);
using cl_bool = cl_uint;  // OpenCL 1.2 cl_bool; ABI-compatible for the CL_TRUE read below
using FnEnqueueReadBuffer = cl_int (*)(cl_command_queue, cl_mem, cl_bool, size_t, size_t, void*, cl_uint, const void*, void*);
using FnFinish = cl_int (*)(cl_command_queue);

struct OpenClApi {
    void* handle = nullptr;
    FnGetPlatformIDs get_platform_ids = nullptr;
    FnGetPlatformInfo get_platform_info = nullptr;
    FnGetDeviceIDs get_device_ids = nullptr;
    FnGetDeviceInfo get_device_info = nullptr;
    FnCreateContext create_context = nullptr;
    FnReleaseContext release_context = nullptr;
    FnCreateCommandQueue create_command_queue = nullptr;
    FnReleaseCommandQueue release_command_queue = nullptr;
    FnCreateBuffer create_buffer = nullptr;
    FnReleaseMemObject release_mem_object = nullptr;
    FnEnqueueReadBuffer enqueue_read_buffer = nullptr;
    FnFinish finish = nullptr;
};

template <typename T>
bool load_symbol(void* handle, const char* name, T& out) {
    out = reinterpret_cast<T>(dlsym(handle, name));
    if (out == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "missing OpenCL symbol: %s", name);
    }
    return out != nullptr;
}

std::string info_string(FnGetDeviceInfo fn, cl_device_id device, cl_uint param) {
    size_t size = 0;
    if (fn(device, param, 0, nullptr, &size) != CL_SUCCESS || size == 0) return {};
    std::vector<char> buffer(size);
    return fn(device, param, size, buffer.data(), nullptr) == CL_SUCCESS ? std::string(buffer.data()) : std::string{};
}

std::string platform_string(FnGetPlatformInfo fn, cl_platform_id platform, cl_uint param) {
    size_t size = 0;
    if (fn(platform, param, 0, nullptr, &size) != CL_SUCCESS || size == 0) return {};
    std::vector<char> buffer(size);
    return fn(platform, param, size, buffer.data(), nullptr) == CL_SUCCESS ? std::string(buffer.data()) : std::string{};
}

bool load_opencl_api(OpenClApi& api, std::string& loaded_path, std::string& dl_error) {
    const char* candidates[] = {
        "libOpenCL.so",
        "/vendor/lib64/libOpenCL.so",
        "/system/vendor/lib64/libOpenCL.so",
        "/vendor/lib64/libOpenCL_adreno.so",
    };
    for (const char* candidate : candidates) {
        dlerror();
        api.handle = dlopen(candidate, RTLD_NOW | RTLD_LOCAL);
        if (api.handle != nullptr) {
            loaded_path = candidate;
            __android_log_print(ANDROID_LOG_INFO, kTag, "OpenCL library loaded: %s", candidate);
            break;
        }
        const char* error = dlerror();
        dl_error = error != nullptr ? error : "unknown dlopen error";
        __android_log_print(ANDROID_LOG_WARN, kTag, "dlopen('%s') failed: %s", candidate, dl_error.c_str());
    }
    if (api.handle == nullptr) return false;
#define LOAD(field, symbol) \
    if (!load_symbol(api.handle, symbol, api.field)) return false
    LOAD(get_platform_ids, "clGetPlatformIDs");
    LOAD(get_platform_info, "clGetPlatformInfo");
    LOAD(get_device_ids, "clGetDeviceIDs");
    LOAD(get_device_info, "clGetDeviceInfo");
    LOAD(create_context, "clCreateContext");
    LOAD(release_context, "clReleaseContext");
    LOAD(create_command_queue, "clCreateCommandQueue");
    LOAD(release_command_queue, "clReleaseCommandQueue");
    LOAD(create_buffer, "clCreateBuffer");
    LOAD(release_mem_object, "clReleaseMemObject");
    LOAD(enqueue_read_buffer, "clEnqueueReadBuffer");
    LOAD(finish, "clFinish");
#undef LOAD
    return true;
}

/** 4 KiB host-pattern buffer round-trip. Returns "" on success, else the failed stage. */
std::string compute_sanity(OpenClApi& api, cl_device_id device) {
    cl_int err = CL_SUCCESS;
    cl_context context = api.create_context(nullptr, 1, &device, nullptr, nullptr, &err);
    if (context == nullptr || err != CL_SUCCESS) return "create_context";
    cl_command_queue queue = api.create_command_queue(context, device, 0, &err);
    if (queue == nullptr || err != CL_SUCCESS) {
        api.release_context(context);
        return "create_command_queue";
    }
    constexpr size_t bytes = 4096;
    std::vector<uint8_t> input(bytes);
    std::vector<uint8_t> output(bytes, 0);
    for (size_t i = 0; i < bytes; ++i) input[i] = static_cast<uint8_t>(i * 31u + 7u);
    cl_mem buffer = api.create_buffer(context, CL_MEM_READ_WRITE | CL_MEM_COPY_HOST_PTR, bytes, input.data(), &err);
    if (buffer == nullptr || err != CL_SUCCESS) {
        api.release_command_queue(queue);
        api.release_context(context);
        return "create_buffer";
    }
    err = api.enqueue_read_buffer(queue, buffer, CL_TRUE, 0, bytes, output.data(), 0, nullptr, nullptr);
    const bool read_ok = err == CL_SUCCESS && std::memcmp(input.data(), output.data(), bytes) == 0;
    const cl_int finish_err = api.finish(queue);
    api.release_mem_object(buffer);
    api.release_command_queue(queue);
    api.release_context(context);
    if (!read_ok) return "enqueue_read_buffer_or_mismatch";
    if (finish_err != CL_SUCCESS) return "finish";
    return "";
}

std::string probe_opencl() {
    OpenClApi api;
    std::string loaded_path;
    std::string dl_error;
    if (!load_opencl_api(api, loaded_path, dl_error)) {
        return "{\"probe\":\"opencl\",\"status\":\"UNAVAILABLE\",\"reason\":\"dlopen failed\",\"dlerror\":\"" +
               json_escape(dl_error) + "\"}";
    }

    std::string json = "{\"probe\":\"opencl\",\"library\":\"" + json_escape(loaded_path) +
                       "\",\"status\":\"NO_GPU_DEVICE\",\"platforms\":[";
    bool any_platform = false;
    bool any_gpu_device = false;
    bool any_compute_ok = false;

    cl_uint platform_count = 0;
    cl_int rc = api.get_platform_ids(0, nullptr, &platform_count);
    if (rc != CL_SUCCESS || platform_count == 0) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "clGetPlatformIDs rc=%d count=%u", rc, platform_count);
        if (platform_count > 8) platform_count = 8;
    }
    std::vector<cl_platform_id> platforms(platform_count);
    if (rc == CL_SUCCESS && platform_count > 0 &&
        api.get_platform_ids(platform_count, platforms.data(), nullptr) != CL_SUCCESS) {
        json += "],\"status\":\"PLATFORM_ENUM_FAILED\"}";
        dlclose(api.handle);
        return json;
    }

    for (cl_platform_id platform : platforms) {
        const std::string platform_name = platform_string(api.get_platform_info, platform, CL_PLATFORM_NAME);
        __android_log_print(ANDROID_LOG_INFO, kTag, "OpenCL platform: %s", platform_name.c_str());
        cl_uint device_count = 0;
        if (api.get_device_ids(platform, CL_DEVICE_TYPE_GPU, 0, nullptr, &device_count) != CL_SUCCESS ||
            device_count == 0) {
            continue;
        }
        if (device_count > 8) device_count = 8;
        std::vector<cl_device_id> devices(device_count);
        if (api.get_device_ids(platform, CL_DEVICE_TYPE_GPU, device_count, devices.data(), nullptr) != CL_SUCCESS) {
            continue;
        }
        if (any_platform) json += ",";
        any_platform = true;
        json += "{\"name\":\"" + json_escape(platform_name) + "\",\"devices\":[";
        bool first_device = true;
        for (cl_device_id device : devices) {
            any_gpu_device = true;
            const std::string name = info_string(api.get_device_info, device, CL_DEVICE_NAME);
            const std::string vendor = info_string(api.get_device_info, device, CL_DEVICE_VENDOR);
            const std::string version = info_string(api.get_device_info, device, CL_DEVICE_VERSION);
            const std::string driver = info_string(api.get_device_info, device, CL_DRIVER_VERSION);
            const std::string extensions = info_string(api.get_device_info, device, CL_DEVICE_EXTENSIONS);
            __android_log_print(ANDROID_LOG_INFO, kTag, "OpenCL GPU: name='%s' vendor='%s' version='%s'",
                                name.c_str(), vendor.c_str(), version.c_str());
            const std::string failed_stage = compute_sanity(api, device);
            const bool compute_ok = failed_stage.empty();
            any_compute_ok = any_compute_ok || compute_ok;
            if (!first_device) json += ",";
            first_device = false;
            json += "{\"name\":\"" + json_escape(name) + "\",\"vendor\":\"" + json_escape(vendor) +
                    "\",\"version\":\"" + json_escape(version) + "\",\"driverVersion\":\"" +
                    json_escape(driver) + "\",\"extensionsTruncated\":" +
                    (extensions.size() > 256 ? "true" : "false") + ",\"extensionsPrefix\":\"" +
                    json_escape(extensions, 256) + "\",\"computeIo\":\"" +
                    (compute_ok ? std::string("COMPUTE_IO_VALIDATED") : "FAILED:" + failed_stage) + "\"}";
        }
        json += "]}";
    }

    json += "]";
    json += ",\"status\":\"";
    if (!any_platform && !any_gpu_device) {
        json += platform_count == 0 ? "NO_PLATFORM" : "NO_GPU_DEVICE";
    } else if (any_compute_ok) {
        json += "COMPUTE_IO_VALIDATED";
    } else {
        json += "GPU_DEVICE_FOUND_BUT_IO_FAILED";
    }
    json += "\"}";
    dlclose(api.handle);
    return json;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_dev_lai_runtime_inference_NativeBindings_probeKgsl(JNIEnv* env, jclass) {
    const std::string result = probe_kgsl();
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_lai_runtime_inference_NativeBindings_probeOpenCl(JNIEnv* env, jclass) {
    const std::string result = probe_opencl();
    return env->NewStringUTF(result.c_str());
}
