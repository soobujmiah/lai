#include "llama_session.h"

#include "ggml-backend.h"

#include <android/log.h>
#include <sched.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <fstream>
#include <iostream>
#include <mutex>
#include <streambuf>
#include <stdexcept>
#include <string>
#include <string_view>
#include <thread>
#include <utility>
#include <vector>

namespace lai {
namespace {

using Clock = std::chrono::steady_clock;
constexpr const char* kLogTag = "LAI-llama";
constexpr const char* kSystemPrompt =
    "You are LAI, a private on-device assistant. Be concise and accurate. "
    "When the user writes in Bangla, reply in simple natural Bangla with short sentences. "
    "আপনি LAI। বাংলায় সহজ, ছোট বাক্যে উত্তর দিন।";

// Generation never uses more than four compute threads (see worker_threads), so it is pinned to the
// four fastest cores; the thermal governor may lower the thread count but never the core class.
constexpr int kPinnedCores = 4;

long long elapsed_us(Clock::time_point start, Clock::time_point end) {
    return std::chrono::duration_cast<std::chrono::microseconds>(end - start).count();
}

// Core selection. Snapdragon (and most big.LITTLE) kernels number CPUs from the slowest cluster
// upwards: on SM8735 cpu0-1 are Cortex-A520, cpu7 is the Cortex-X4 prime core. The previous code
// assumed the opposite: it pinned generation to cpu0-3 (the SLOWEST cores) and parked the thread on
// cpu7 between replies. ggml creates its compute workers from the calling thread for each graph, so
// they inherited that slow mask. Cores are now ranked by their reported maximum frequency.
std::vector<int> fastest_cores(int count) {
    const int total = std::max(1, static_cast<int>(std::thread::hardware_concurrency()));
    std::vector<std::pair<long long, int>> ranked;
    for (int cpu = 0; cpu < total; ++cpu) {
        long long khz = 0;
        std::ifstream input("/sys/devices/system/cpu/cpu" + std::to_string(cpu) + "/cpufreq/cpuinfo_max_freq");
        if (input) input >> khz;
        ranked.emplace_back(khz, cpu);
    }
    // Highest frequency first; on ties prefer the higher-numbered core (later clusters are bigger).
    std::sort(ranked.begin(), ranked.end(), [](const auto& a, const auto& b) {
        return a.first != b.first ? a.first > b.first : a.second > b.second;
    });
    std::vector<int> cores;
    for (int index = 0; index < std::min<int>(count, static_cast<int>(ranked.size())); ++index) {
        cores.push_back(ranked[static_cast<size_t>(index)].second);
    }
    return cores;
}

void pin_to_fast_cores(int count) {
    const std::vector<int> cores = fastest_cores(count);
    if (cores.empty()) return;
    cpu_set_t mask; CPU_ZERO(&mask);
    for (const int core : cores) CPU_SET(core, &mask);
    if (sched_setaffinity(0, sizeof(mask), &mask) == 0) {
        std::string list;
        for (const int core : cores) list += (list.empty() ? "" : ",") + std::to_string(core);
        __android_log_print(ANDROID_LOG_INFO, kLogTag, "core: generation pinned to fastest cores %s", list.c_str());
    }
}

/** Gives the calling thread back to the Android scheduler (all cores) between replies. */
void release_core_pinning() {
    const int total = std::max(1, static_cast<int>(std::thread::hardware_concurrency()));
    cpu_set_t mask; CPU_ZERO(&mask);
    for (int cpu = 0; cpu < total; ++cpu) CPU_SET(cpu, &mask);
    sched_setaffinity(0, sizeof(mask), &mask);
}

std::string normalized_role(const std::string& role) {
    if (role == "user" || role == "assistant" || role == "system") return role;
    throw std::invalid_argument("Conversation contains an unsupported role");
}

std::string apply_chat_template(const llama_model* model, const std::vector<ChatMessage>& conversation) {
    if (conversation.empty()) throw std::invalid_argument("Conversation cannot be empty");
    std::vector<std::string> roles;
    std::vector<std::string> contents;
    roles.reserve(conversation.size() + 1U);
    contents.reserve(conversation.size() + 1U);
    roles.emplace_back("system");
    contents.emplace_back(kSystemPrompt);
    for (const auto& message : conversation) {
        if (message.content.empty()) continue;
        const std::string role = normalized_role(message.role);
        if (role == "system") {
            contents.front().append("\n").append(message.content);
            continue;
        }
        roles.emplace_back(role);
        contents.emplace_back(message.content);
    }
    if (roles.size() == 1U) throw std::invalid_argument("Conversation has no non-empty messages");

    std::vector<llama_chat_message> messages;
    messages.reserve(roles.size());
    for (size_t index = 0; index < roles.size(); ++index) {
        messages.push_back({roles[index].c_str(), contents[index].c_str()});
    }

    const char* chat_template = llama_model_chat_template(model, nullptr);
    if (chat_template == nullptr || chat_template[0] == '\0') {
        throw std::runtime_error("GGUF model has no chat template; use an instruct/chat model with tokenizer.chat_template metadata");
    }
    int32_t required = llama_chat_apply_template(
        chat_template, messages.data(), messages.size(), true, nullptr, 0
    );
    if (required <= 0) {
        throw std::runtime_error("GGUF chat template could not format this conversation; check model metadata and supported roles");
    }
    std::vector<char> formatted(static_cast<size_t>(required) + 1U);
    const int32_t written = llama_chat_apply_template(
        chat_template,
        messages.data(),
        messages.size(),
        true,
        formatted.data(),
        static_cast<int32_t>(formatted.size())
    );
    if (written < 0) throw std::runtime_error("Model chat template could not be applied");
    return {formatted.data(), static_cast<size_t>(written)};
}

std::vector<llama_token> tokenize(const llama_vocab* vocab, const std::string& text) {
    const int32_t required = -llama_tokenize(
        vocab, text.data(), static_cast<int32_t>(text.size()), nullptr, 0, true, true
    );
    if (required <= 0) throw std::runtime_error("Prompt tokenization failed");
    std::vector<llama_token> tokens(static_cast<size_t>(required));
    const int32_t written = llama_tokenize(
        vocab,
        text.data(),
        static_cast<int32_t>(text.size()),
        tokens.data(),
        static_cast<int32_t>(tokens.size()),
        true,
        true
    );
    if (written < 0) throw std::runtime_error("Prompt tokenization buffer was rejected");
    tokens.resize(static_cast<size_t>(written));
    return tokens;
}

std::string token_piece(const llama_vocab* vocab, llama_token token) {
    std::vector<char> buffer(256);
    int32_t written = llama_token_to_piece(vocab, token, buffer.data(), static_cast<int32_t>(buffer.size()), 0, true);
    if (written < 0) {
        buffer.resize(static_cast<size_t>(-written));
        written = llama_token_to_piece(vocab, token, buffer.data(), static_cast<int32_t>(buffer.size()), 0, true);
    }
    if (written < 0) throw std::runtime_error("Generated token could not be converted to UTF-8 bytes");
    return {buffer.data(), static_cast<size_t>(written)};
}

}  // namespace

// Routes std::cerr into logcat under the LAI-llama tag AND keeps a bounded tail of everything
// ggml writes there. ggml-vulkan reports hard errors such as "Compute pipeline creation failed
// for <pipeline>" through std::cerr, which Android apps otherwise drop to /dev/null. Capturing
// the tail lets a failed generation carry the offending shader name into the app error message,
// LaiLog and the diagnostics export — no adb/logcat extraction needed.
class LogcatStreambuf final : public std::streambuf {
public:
    explicit LogcatStreambuf(const char* tag) : tag_(tag) {}

    /** Bounded tail of what ggml wrote to std::cerr since startup (newest bytes last). */
    std::string tail() const { return tail_; }

protected:
    int overflow(int ch) override {
        if (ch == traits_type::eof()) return traits_type::not_eof(ch);
        consume(static_cast<char>(ch));
        return ch;
    }

    std::streamsize xsputn(const char* text, std::streamsize count) override {
        for (std::streamsize i = 0; i < count; ++i) consume(text[i]);
        return count;
    }

private:
    void consume(char ch) {
        if (ch == '\n') {
            flush();
        } else {
            line_.push_back(ch);
            tail_.push_back(ch);
            if (line_.size() >= 1024) flush();
            if (tail_.size() > kMaxTailBytes) tail_.erase(0, tail_.size() - kMaxTailBytes);
        }
    }

    void flush() {
        if (!line_.empty()) {
            __android_log_write(ANDROID_LOG_ERROR, tag_, line_.c_str());
            line_.clear();
        }
    }

    static constexpr size_t kMaxTailBytes = 4096;
    const char* tag_;
    std::string line_;
    std::string tail_;
};

LogcatStreambuf* g_cerr_buf = nullptr;

std::string captured_cerr_tail() {
    return g_cerr_buf != nullptr ? g_cerr_buf->tail() : std::string();
}

// Diagnostic instrumentation for the 2026-09-03 Hexagon/OpenCL shared-init hang investigation
// (docs/device-results/2026-09-03-redmi-turbo-4-pro-hexagon-v73.md). Kept permanently: it is
// cheap (a handful of log lines per process lifetime, not per token/request) and answers "what
// was the last stage reached before a block" for any future accelerator qualification, not just
// this one. Deliberately a distinct tag from kLogTag ("LAI-llama", which also carries verbose
// llama.cpp/ggml internal logging) so `scripts/device/lai_adb.sh` and a human can grep it alone.
constexpr const char* kDiagTag = "LAI-diag";

void initialize_llama_once() {
    static std::once_flag once;
    const auto call_start = Clock::now();
    __android_log_print(ANDROID_LOG_INFO, kDiagTag, "init_once: call (may be a no-op if already run)");
    std::call_once(once, [] {
        const auto stage_start = Clock::now();
        __android_log_print(ANDROID_LOG_INFO, kDiagTag, "init_once: ENTER (first call in this process)");
        static LogcatStreambuf cerr_buf(kLogTag);
        g_cerr_buf = &cerr_buf;
        std::cerr.rdbuf(&cerr_buf);
        llama_log_set([](enum ggml_log_level level, const char* text, void*) {
            const int priority = level >= GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_DEBUG;
            __android_log_write(priority, kLogTag, text);
        }, nullptr);
        __android_log_print(ANDROID_LOG_INFO, kDiagTag, "init_once: calling llama_backend_init()");
        const auto backend_init_start = Clock::now();
        llama_backend_init();
        __android_log_print(
            ANDROID_LOG_INFO, kDiagTag, "init_once: llama_backend_init() returned after %lld us",
            elapsed_us(backend_init_start, Clock::now())
        );
        __android_log_print(ANDROID_LOG_INFO, kDiagTag, "init_once: calling ggml_backend_load_all()");
        const auto load_all_start = Clock::now();
        ggml_backend_load_all();
        __android_log_print(
            ANDROID_LOG_INFO, kDiagTag, "init_once: ggml_backend_load_all() returned after %lld us",
            elapsed_us(load_all_start, Clock::now())
        );
        __android_log_print(
            ANDROID_LOG_INFO, kDiagTag, "init_once: EXIT, total %lld us",
            elapsed_us(stage_start, Clock::now())
        );
    });
    __android_log_print(
        ANDROID_LOG_INFO, kDiagTag, "init_once: returning to caller after %lld us",
        elapsed_us(call_start, Clock::now())
    );
}

class LlamaSession final : public BackendSession {
public:
    LlamaSession(llama_model* model, llama_context* context, int baseline_threads)
        : model_(model),
          context_(context),
          vocab_(llama_model_get_vocab(model)),
          applied_threads_(baseline_threads) {}

    ~LlamaSession() override {
        if (context_ != nullptr) llama_free(context_);
        if (model_ != nullptr) llama_model_free(model_);
    }

    int count_tokens(const std::vector<ChatMessage>& conversation) override {
        const auto lock_wait_start = Clock::now();
        std::lock_guard<std::mutex> lock(generation_mutex_);
        const auto start = Clock::now();
        // The shared generation_mutex_ is a suspected stall point (stage COUNTING_TOKENS in the
        // diagnostics export): if generate() holds it, this blocks with no visible progress.
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "count_tokens: lock acquired after %lld us", elapsed_us(lock_wait_start, start)
        );
        const int count = static_cast<int>(tokenize(vocab_, apply_chat_template(model_, conversation)).size());
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "count_tokens: %d tokens in %lld us", count, elapsed_us(start, Clock::now())
        );
        return count;
    }

    GenerationResult generate(
        const std::vector<ChatMessage>& conversation,
        const GenerationOptions& options,
        const TokenCallback& on_token,
        const CancelCallback& is_cancelled
    ) override {
        const auto lock_wait_start = Clock::now();
        std::lock_guard<std::mutex> lock(generation_mutex_);
        if (options.max_new_tokens < 1 || options.max_new_tokens > 4096) {
            throw std::invalid_argument("maxNewTokens is outside the supported range");
        }

        const auto total_start = Clock::now();
        // Adaptive cores: when idle the process stays on little cores (cool, efficient).
        // When user sends a message, burst to big cores for the whole generation, then return.
        pin_to_fast_cores(kPinnedCores);
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "generate: lock acquired after %lld us", elapsed_us(lock_wait_start, total_start)
        );
        const std::string templated = apply_chat_template(model_, conversation);
        const auto template_end = Clock::now();
        std::vector<llama_token> prompt_tokens = tokenize(vocab_, templated);
        const auto tokenize_end = Clock::now();
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "generate: template %zu chars in %lld us, tokenize %zu tokens in %lld us",
            templated.size(), elapsed_us(total_start, template_end),
            prompt_tokens.size(), elapsed_us(template_end, tokenize_end)
        );
        const int32_t context_size = static_cast<int32_t>(llama_n_ctx(context_));
        if (static_cast<int64_t>(prompt_tokens.size()) + options.max_new_tokens > context_size) {
            throw std::runtime_error("Conversation and requested response exceed the loaded context size");
        }

        // Any exception below leaves the KV cache in an uncertain state relative to kv_tokens_,
        // so the reuse bookkeeping is invalidated wholesale rather than guessed at.
        try {

        // KV-prefix reuse. Device evidence (0.9.0, six generations): TTFT grew linearly from
        // 6.2 s to 17.0 s because every request cleared the memory and re-prefilled the whole
        // conversation at ~28 tok/s. A chat conversation only ever grows at the tail, so the
        // tokens already decoded for the previous request are byte-identical up to the point
        // where the new turn begins. Keep the longest common prefix, drop everything after it
        // ([reused, inf) via llama_memory_seq_rm), and prefill only the suffix.
        //
        // The reuse ceiling is prompt-size minus one: at least one prompt token must always be
        // decoded so the sampler has fresh logits for position -1.
        llama_memory_t memory = llama_get_memory(context_);
        size_t reused = 0;
        const size_t reuse_ceiling = std::min(kv_tokens_.size(), prompt_tokens.size() - 1U);
        while (reused < reuse_ceiling && kv_tokens_[reused] == prompt_tokens[reused]) ++reused;
        if (reused == 0) {
            llama_memory_clear(memory, true);
            kv_tokens_.clear();
        } else if (llama_memory_seq_rm(memory, 0, static_cast<llama_pos>(reused), -1)) {
            kv_tokens_.resize(reused);
        } else {
            // The memory backend refused a partial removal; fall back to a full re-prefill.
            llama_memory_clear(memory, true);
            kv_tokens_.clear();
            reused = 0;
        }
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "generate: reusing %zu of %zu prompt tokens from the KV cache",
            reused, prompt_tokens.size()
        );

        const auto prompt_start = Clock::now();
        // Hotfix-2 on SM8735 heating: prefill must use big cluster even if governor throttled to 2.
        if (applied_threads_ < 4) {
            llama_set_n_threads(context_, 4, 4);
            __android_log_print(ANDROID_LOG_INFO, kLogTag, "hotfix: force prefill threads %d -> 4", applied_threads_);
            applied_threads_ = 4;
            requested_threads_.store(4, std::memory_order_relaxed);
        }
        // Smaller prompt chunks bound how long a single uninterruptible llama_decode call runs,
        // so Stop is observed promptly instead of after a whole 512-token batch.
        // Hotfix 2026-08-17 (run 28671: 128/334 in 179 sec = 0.7 tok/s, device hot). Halve again to 32
        // and shorten prompt 334→~180 tokens to keep each decode bounded and cut heat.
        const int32_t batch_size = std::max(1, std::min(32, context_size));
        size_t offset = reused;
        while (offset < prompt_tokens.size()) {
            if (is_cancelled()) throw std::runtime_error("Generation cancelled");
            apply_thread_limit_locked();
            const int32_t count = static_cast<int32_t>(
                std::min(prompt_tokens.size() - offset, static_cast<size_t>(batch_size))
            );
            llama_batch batch = llama_batch_get_one(prompt_tokens.data() + offset, count);
            if (llama_decode(context_, batch) != 0) throw std::runtime_error("Prompt evaluation failed");
            // kv_tokens_ mirrors exactly what has entered the KV cache, chunk by chunk, so a
            // cancellation between chunks still leaves the bookkeeping truthful.
            kv_tokens_.insert(
                kv_tokens_.end(),
                prompt_tokens.begin() + static_cast<std::ptrdiff_t>(offset),
                prompt_tokens.begin() + static_cast<std::ptrdiff_t>(offset + static_cast<size_t>(count))
            );
            offset += static_cast<size_t>(count);
            // Per-chunk progress: four device reports could not distinguish "prefill is slow"
            // from "prefill is wedged". This names the exact chunk where progress stops.
            __android_log_print(
                ANDROID_LOG_INFO, kLogTag,
                "generate: prefill %zu/%zu tokens at %lld us",
                offset, prompt_tokens.size(), elapsed_us(prompt_start, Clock::now())
            );
        }
        const auto prompt_end = Clock::now();
        const long long prefill_us = elapsed_us(prompt_start, prompt_end);
        const size_t evaluated = prompt_tokens.size() - reused;
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "generate: prefill done, %zu new of %zu total tokens in %lld us (%.1f tok/s)",
            evaluated, prompt_tokens.size(), prefill_us,
            prefill_us > 0 ? static_cast<double>(evaluated) * 1e6 / static_cast<double>(prefill_us) : 0.0
        );

        llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
        if (sampler == nullptr) throw std::runtime_error("Sampler allocation failed");
        struct SamplerGuard {
            llama_sampler* value;
            ~SamplerGuard() { llama_sampler_free(value); }
        } sampler_guard{sampler};

        if (options.temperature <= 0.0F) {
            llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
        } else {
            // Apply penalties before nucleus filtering. If top-p first discards alternatives,
            // the penalty can only reweight the already truncated set and may leave a repeated
            // token with no useful alternative. This affects output quality, particularly in
            // short or repetitive conversations. llama_sampler_sample accepts each selected
            // token into this chain, so the penalty window tracks generated tokens.
            llama_sampler_chain_add(sampler, llama_sampler_init_penalties(
                llama_vocab_n_tokens(vocab_), 64, 1.1F, 0.0F, 0.0F
            ));
            llama_sampler_chain_add(sampler, llama_sampler_init_top_p(std::clamp(options.top_p, 0.05F, 1.0F), 1));
            llama_sampler_chain_add(sampler, llama_sampler_init_temp(std::clamp(options.temperature, 0.05F, 2.0F)));
            const uint32_t seed = options.seed < 0
                ? LLAMA_DEFAULT_SEED
                : static_cast<uint32_t>(options.seed & 0xFFFFFFFFLL);
            llama_sampler_chain_add(sampler, llama_sampler_init_dist(seed));
        }

        const auto decode_start = Clock::now();
        Clock::time_point first_token_time{};
        int generated = 0;
        while (generated < options.max_new_tokens) {
            if (is_cancelled()) break;
            apply_thread_limit_locked();
            llama_token token = llama_sampler_sample(sampler, context_, -1);
            if (llama_vocab_is_eog(vocab_, token)) break;
            const std::string piece = token_piece(vocab_, token);
            if (generated == 0) {
                first_token_time = Clock::now();
                __android_log_print(
                    ANDROID_LOG_INFO, kLogTag,
                    "generate: first token sampled at %lld us from start",
                    elapsed_us(total_start, first_token_time)
                );
            }
            if (!piece.empty() && !on_token(piece)) break;
            ++generated;
            llama_batch batch = llama_batch_get_one(&token, 1);
            if (llama_decode(context_, batch) != 0) throw std::runtime_error("Generated-token evaluation failed");
            // The generated token is now part of the KV cache; recording it means the NEXT
            // request's templated prompt (which embeds this reply as assistant text) can match
            // it in the common-prefix scan instead of re-prefilling the whole reply.
            kv_tokens_.push_back(token);
        }
        const auto end = Clock::now();
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "generate: done, %d tokens in %lld us total",
            generated, elapsed_us(total_start, end)
        );
        release_core_pinning();
        return GenerationResult{
            static_cast<int>(prompt_tokens.size()),
            generated,
            elapsed_us(prompt_start, prompt_end),
            generated > 0 ? elapsed_us(total_start, first_token_time) : elapsed_us(total_start, end),
            elapsed_us(decode_start, end),
            elapsed_us(total_start, end),
            static_cast<int>(evaluated),
        };

        } catch (const std::exception& error) {
            // The KV cache may hold a partial or failed decode; never let kv_tokens_ overstate
            // what is actually cached. Next request pays a full prefill, which is always correct.
            llama_memory_clear(llama_get_memory(context_), true);
            kv_tokens_.clear();
            release_core_pinning();
            // Attach whatever ggml-vulkan last wrote to std::cerr (e.g. "Compute pipeline
            // creation failed for <pipeline>") so the failure names the offending shader in the
            // app error, LaiLog and the diagnostics export instead of a generic message.
            const std::string tail = captured_cerr_tail();
            if (!tail.empty()) {
                throw std::runtime_error(std::string(error.what()) + " — " + tail);
            }
            throw;
        } catch (...) {
            llama_memory_clear(llama_get_memory(context_), true);
            kv_tokens_.clear();
            release_core_pinning();
            throw;
        }
    }

    void set_thread_limit(int decode_threads) override {
        // Recorded from the UI thread; consumed by the decode loop at its next safe point.
        requested_threads_.store(decode_threads, std::memory_order_relaxed);
    }

private:
    /** Applies a pending thermal thread budget between llama_decode calls; never during one. */
    void apply_thread_limit_locked() {
        const int requested = requested_threads_.load(std::memory_order_relaxed);
        if (requested > 0 && requested != applied_threads_) {
            llama_set_n_threads(context_, requested, requested);
            __android_log_print(
                ANDROID_LOG_INFO, kLogTag,
                "thermal: decode threads %d -> %d", applied_threads_, requested
            );
            applied_threads_ = requested;
        }
    }

    llama_model* model_;
    llama_context* context_;
    const llama_vocab* vocab_;
    std::mutex generation_mutex_;
    std::atomic<int> requested_threads_{0};
    int applied_threads_;
    // Exact token sequence currently resident in the KV cache (prompt + generated tokens),
    // maintained strictly after each successful llama_decode. Guarded by generation_mutex_.
    std::vector<llama_token> kv_tokens_;
};

std::unique_ptr<BackendSession> build_llama_session(
    const std::string& model_path,
    int context_size,
    int gpu_layers,
    const char* gpu_device_name,
    std::string& error
) {
        initialize_llama_once();
        __android_log_print(
            ANDROID_LOG_INFO, kDiagTag,
            "build_llama_session: ENTER gpu_layers=%d gpu_device_name='%s'",
            gpu_layers, gpu_device_name != nullptr ? gpu_device_name : "(none)"
        );
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = gpu_layers;
        // Zero offloaded weight layers is not a CPU-only device selection. A null devices
        // list means "all available devices" in the pinned llama.cpp API. On the Redmi
        // Turbo 4 Pro that made a llama-cpu session allocate a Vulkan0 compute buffer and
        // schedule work across Vulkan and CPU, despite reporting 0/29 GPU layers. Keep the
        // validated CPU path entirely on CPU, including KV/compute operations.
        if (gpu_layers == 0) {
            ggml_backend_dev_t cpu_device = ggml_backend_dev_by_name("CPU");
            if (cpu_device == nullptr) {
                cpu_device = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
            }
            if (cpu_device == nullptr) {
                error = "No ggml CPU device is registered";
                return nullptr;
            }
            static ggml_backend_dev_t cpu_only_devices[2] = {cpu_device, nullptr};
            model_params.devices = cpu_only_devices;
            __android_log_print(ANDROID_LOG_INFO, kLogTag, "device: pinned CPU session to '%s' only", ggml_backend_dev_name(cpu_device));
        }
        // When several GPU backends are compiled into one artifact (Vulkan + OpenCL on the
        // Adreno track) llama.cpp's default device selection is ambiguous. Pin the model to
        // exactly the accelerator this LAI backend represents (plus CPU for the non-offloaded
        // remainder) so offload can never land on the other GPU backend's device.
        static ggml_backend_dev_t g_pinned_devices[3] = {nullptr, nullptr, nullptr};
        if (gpu_layers > 0 && gpu_device_name != nullptr) {
            const auto pin_start = Clock::now();
            __android_log_print(ANDROID_LOG_INFO, kDiagTag, "build_llama_session: device-pin ENTER (enumerating ggml devices)");
            ggml_backend_dev_t gpu_device = nullptr;
            const size_t device_count = ggml_backend_dev_count();
            for (size_t index = 0; index < device_count; ++index) {
                ggml_backend_dev_t candidate = ggml_backend_dev_get(index);
                if (candidate == nullptr) continue;
                const enum ggml_backend_dev_type type = ggml_backend_dev_type(candidate);
                if (type != GGML_BACKEND_DEVICE_TYPE_GPU && type != GGML_BACKEND_DEVICE_TYPE_IGPU) continue;
                const char* candidate_name = ggml_backend_dev_name(candidate);
                if (candidate_name != nullptr &&
                    std::string(candidate_name).find(gpu_device_name) != std::string::npos) {
                    gpu_device = candidate;
                    break;
                }
            }
            if (gpu_device == nullptr) {
                error = std::string("No ggml GPU device matching '") + gpu_device_name +
                        "' is registered — the accelerator backend is compiled but unavailable here";
                return nullptr;
            }
            ggml_backend_dev_t cpu_device = ggml_backend_dev_by_name("CPU");
            if (cpu_device == nullptr) {
                cpu_device = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
            }
            g_pinned_devices[0] = gpu_device;
            g_pinned_devices[1] = cpu_device;
            g_pinned_devices[2] = nullptr;
            model_params.devices = g_pinned_devices;
            __android_log_print(
                ANDROID_LOG_INFO, kLogTag,
                "device: pinned offload to '%s' (+ CPU for the remainder)",
                ggml_backend_dev_name(gpu_device)
            );
            __android_log_print(
                ANDROID_LOG_INFO, kDiagTag, "build_llama_session: device-pin EXIT after %lld us",
                elapsed_us(pin_start, Clock::now())
            );
        }
        // GPU offload requires copying weights into the device's buffers. With MMAP the loader
        // keeps tensors in the CPU-mapped file, and llama.cpp deliberately swaps any GPU host
        // buffer to CPU under mmap ("avoid using a host buffer when using mmap") — so an
        // integrated GPU (Adreno 825, whose preferred buft is the host-visible Vulkan_Host)
        // offloads 0 layers and silently runs on CPU (device evidence: 'offloaded 0/29 layers to
        // GPU' + 'cannot be used with preferred buffer type Vulkan_Host, using CPU instead').
        // Use LOAD_MODE_NONE for GPU offload so weights land in Vulkan buffers; keep MMAP for
        // the pure-CPU path (fast mmap load, no copies).
        model_params.load_mode = gpu_layers > 0 ? LLAMA_LOAD_MODE_NONE : LLAMA_LOAD_MODE_MMAP;
        __android_log_print(
            ANDROID_LOG_INFO, kDiagTag,
            "build_llama_session: MODEL_LOAD_BEGIN calling llama_model_load_from_file() "
            "-- this is where backend buffer/device init (e.g. a FastRPC/DSP session open) "
            "would happen for an offload device; if no MODEL_LOAD_END ever follows, the block "
            "is inside this vendor call, not in LAI code"
        );
        const auto model_load_start = Clock::now();
        llama_model* model = llama_model_load_from_file(model_path.c_str(), model_params);
        __android_log_print(
            ANDROID_LOG_INFO, kDiagTag, "build_llama_session: MODEL_LOAD_END after %lld us, model=%p",
            elapsed_us(model_load_start, Clock::now()), static_cast<void*>(model)
        );
        if (model == nullptr) {
            error = "llama.cpp could not load the GGUF model";
            return nullptr;
        }

        llama_context_params context_params = llama_context_default_params();
        context_params.n_ctx = static_cast<uint32_t>(context_size);
        context_params.n_batch = static_cast<uint32_t>(std::min(context_size, 256));
        context_params.n_ubatch = context_params.n_batch;
        // Thermal budget, not raw throughput.
        //
        // Field report (Redmi Turbo 4 Pro / SM8735, 8 cores): the previous policy used
        // hardware_concurrency-2 for decode and ALL 8 cores for prompt batches. On a 1+3+4
        // big.LITTLE layout that saturates the little cores too, and they finish their share
        // late, so every batch waits on the slowest core while the whole SoC heats. The device
        // became hot enough to notice within one reply.
        //
        // Half the cores keeps work on the performance cluster, cuts sustained package power
        // roughly in half, and on a 1.5B Q4_K_M model costs little real decode speed because
        // decode is memory-bandwidth bound long before it is core bound.
        const unsigned int hardware_threads = std::max(2U, std::thread::hardware_concurrency());
        const int32_t worker_threads = static_cast<int32_t>(std::clamp(hardware_threads / 2U, 2U, 4U));
        context_params.n_threads = worker_threads;
        context_params.n_threads_batch = worker_threads;
        context_params.no_perf = false;
        // Adreno 825 driver: disable the fused flash-attention path when offloading to Vulkan.
        // It uses a different (fused) pipeline set and is a prime suspect for the
        // vkCmdBindPipeline crash; the standard attention path is far more widely exercised.
        context_params.flash_attn_type = gpu_layers > 0 ? LLAMA_FLASH_ATTN_TYPE_DISABLED : LLAMA_FLASH_ATTN_TYPE_AUTO;

        __android_log_print(
            ANDROID_LOG_INFO, kDiagTag,
            "build_llama_session: CONTEXT_CREATE_BEGIN calling llama_init_from_model() "
            "-- KV cache + compute graph allocation on the target device happens here"
        );
        const auto context_create_start = Clock::now();
        llama_context* context = llama_init_from_model(model, context_params);
        __android_log_print(
            ANDROID_LOG_INFO, kDiagTag, "build_llama_session: CONTEXT_CREATE_END after %lld us, context=%p",
            elapsed_us(context_create_start, Clock::now()), static_cast<void*>(context)
        );
        if (context == nullptr) {
            llama_model_free(model);
            error = "llama.cpp could not allocate the inference context";
            return nullptr;
        }
        __android_log_print(ANDROID_LOG_INFO, kDiagTag, "build_llama_session: EXIT success");
        // Idle: keep process on little cores until user sends a message.
        release_core_pinning();
        return std::make_unique<LlamaSession>(model, context, static_cast<int>(worker_threads));
    }

}  // namespace lai
