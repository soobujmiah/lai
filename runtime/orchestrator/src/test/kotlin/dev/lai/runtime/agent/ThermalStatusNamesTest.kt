package dev.lai.runtime.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class ThermalStatusNamesTest {

    // Raw PowerManager.THERMAL_STATUS_* values: NONE=0 LIGHT=1 MODERATE=2 SEVERE=3
    // CRITICAL=4 EMERGENCY=5 SHUTDOWN=6. Raw ints keep this a pure JVM test.
    @Test
    fun knownStatusesMapToNames() {
        assertEquals("normal", ThermalStatusNames.name(0))
        assertEquals("light", ThermalStatusNames.name(1))
        assertEquals("moderate", ThermalStatusNames.name(2))
        assertEquals("severe", ThermalStatusNames.name(3))
    }

    @Test
    fun criticalAndBeyondReportCritical() {
        assertEquals("critical", ThermalStatusNames.name(4))
        assertEquals("critical", ThermalStatusNames.name(5))
        assertEquals("critical", ThermalStatusNames.name(6))
    }

    @Test
    fun unknownValuesReportCriticalFailSafe() {
        assertEquals("critical", ThermalStatusNames.name(-1))
        assertEquals("critical", ThermalStatusNames.name(99))
    }
}
