// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.protocol.meshtastic

import org.highbridge.core.protocol.SensorReading
import org.meshtastic.proto.Telemetry

/**
 * Every sensor value in a Meshtastic telemetry report beyond battery, voltage, channel use, temperature,
 * humidity and pressure (those keep their own fields). Units follow the Meshtastic protobufs.
 */
object TelemetryReadings {
    fun of(t: Telemetry): List<SensorReading> = buildList {
        fun add(name: String, v: Number?, unit: String = "") { if (v != null && !v.toDouble().isNaN()) add(SensorReading(name, v.toDouble(), unit)) }
        t.environment_metrics?.let { e ->
            // Worked out here from temperature and humidity: the temperature at which dew (or fog) forms.
            dewPointC(e.temperature, e.relative_humidity)?.let { add("Dew point", it, "°C") }
            add("Air quality (IAQ)", e.iaq)
            add("Gas resistance", e.gas_resistance, "MΩ")
            add("Current", e.current, "mA")
            add("Light", e.lux, "lx")
            add("White light", e.white_lux, "lx")
            add("Infrared light", e.ir_lux, "lx")
            add("Ultraviolet light", e.uv_lux, "lx")
            add("Wind direction", e.wind_direction, "°")
            e.wind_speed?.let { add("Wind speed", it * 3.6, "km/h") }
            e.wind_gust?.let { add("Wind gust", it * 3.6, "km/h") }
            e.wind_lull?.let { add("Wind lull", it * 3.6, "km/h") }
            add("Rain, last hour", e.rainfall_1h, "mm")
            add("Rain, last 24 hours", e.rainfall_24h, "mm")
            add("Soil moisture", e.soil_moisture, "%")
            add("Soil temperature", e.soil_temperature, "°C")
            add("Lightning strikes, last hour", e.lightning_strike_count_1h)
            add("Storm distance", e.lightning_distance_km, "km")
            add("Radiation", e.radiation, "µR/h")
            add("Distance", e.distance, "mm")
            add("Weight", e.weight, "kg")
            listOf(e.one_wire_temperature_ch0, e.one_wire_temperature_ch1, e.one_wire_temperature_ch2, e.one_wire_temperature_ch3,
                e.one_wire_temperature_ch4, e.one_wire_temperature_ch5, e.one_wire_temperature_ch6, e.one_wire_temperature_ch7)
                .forEachIndexed { i, v -> add("Temperature probe ${i + 1}", v, "°C") }
            listOf(e.adc_voltage_ch0, e.adc_voltage_ch1, e.adc_voltage_ch2, e.adc_voltage_ch3,
                e.adc_voltage_ch4, e.adc_voltage_ch5, e.adc_voltage_ch6, e.adc_voltage_ch7)
                .forEachIndexed { i, v -> add("Analog input ${i + 1}", v, "V") }
        }
        t.air_quality_metrics?.let { a ->
            add("PM1.0", a.pm10_environmental ?: a.pm10_standard, "µg/m³")
            add("PM2.5", a.pm25_environmental ?: a.pm25_standard, "µg/m³")
            add("PM4.0", a.pm40_standard, "µg/m³")
            add("PM10", a.pm100_environmental ?: a.pm100_standard, "µg/m³")
            add("CO₂", a.co2, "ppm")
            add("Formaldehyde", a.form_formaldehyde, "ppb")
            add("VOC index", a.pm_voc_idx)
            add("NOx index", a.pm_nox_idx)
            add("Typical particle size", a.particles_tps, "µm")
            // The air sensor's own temperature and humidity, when it has them.
            add("Air sensor temperature", a.co2_temperature ?: a.pm_temperature ?: a.form_temperature, "°C")
            add("Air sensor humidity", a.co2_humidity ?: a.pm_humidity ?: a.form_humidity, "%")
        }
        t.power_metrics?.let { p ->
            add("Channel 1 voltage", p.ch1_voltage, "V"); add("Channel 1 current", p.ch1_current, "mA")
            add("Channel 2 voltage", p.ch2_voltage, "V"); add("Channel 2 current", p.ch2_current, "mA")
            add("Channel 3 voltage", p.ch3_voltage, "V"); add("Channel 3 current", p.ch3_current, "mA")
        }
        t.soil_water_metrics?.let { w ->
            add("Soil pH", w.soil_ph)
            add("Water pH", w.ph)
            add("Electrical conductivity", w.electrical_conductivity, "mS/cm")
            add("Salinity", w.salinity, "mg/l")
            add("Nitrogen", w.nitrogen, "mg/kg")
            add("Phosphorus", w.phosphorus, "mg/kg")
            add("Potassium", w.potassium, "mg/kg")
            add("Dissolved oxygen", w.dissolved_oxygen, "mg/l")
            add("Oxidation-reduction potential", w.orp, "mV")
            add("Chemical oxygen demand", w.chemical_oxygen_demand, "mg/l")
            add("Turbidity", w.turbidity, "NTU")
            add("Nitrate", w.nitrate, "ppm")
            add("Ammonium", w.ammonium, "ppm")
            add("Biochemical oxygen demand", w.biochemical_oxygen_demand, "mg/l")
            add("Sunlight", w.solar_irradiance, "W/m²")
        }
        t.health_metrics?.let { h ->
            add("Heart rate", h.heart_bpm, "bpm")
            add("Blood oxygen", h.spO2, "%")
            add("Body temperature", h.temperature, "°C")
        }
    }

    /**
     * Dew point from air temperature (°C) and relative humidity (%), by the Magnus formula (Sonntag 1990 constants,
     * good to a few tenths of a degree from -45 to 60 °C). Null without both readings or with a humidity of 0.
     */
    fun dewPointC(tempC: Float?, rhPct: Float?): Double? {
        if (tempC == null || rhPct == null || rhPct <= 0f || rhPct > 100f || tempC.isNaN() || rhPct.isNaN()) return null
        val a = 17.62; val b = 243.12
        val g = kotlin.math.ln(rhPct / 100.0) + a * tempC / (b + tempC)
        return kotlin.math.round(b * g / (a - g) * 10.0) / 10.0
    }

    /** English names used above, for translation tests. */
    val NAMES = listOf("Dew point", "Air quality (IAQ)", "Gas resistance", "Current", "Light", "White light", "Infrared light", "Ultraviolet light",
        "Wind direction", "Wind speed", "Wind gust", "Wind lull", "Rain, last hour", "Rain, last 24 hours", "Soil moisture", "Soil temperature",
        "Lightning strikes, last hour", "Storm distance", "Radiation", "Distance", "Weight", "Temperature probe %d", "Analog input %d",
        "PM1.0", "PM2.5", "PM4.0", "PM10", "CO₂", "Formaldehyde", "VOC index", "NOx index", "Typical particle size",
        "Air sensor temperature", "Air sensor humidity", "Channel %d voltage", "Channel %d current", "Heart rate", "Blood oxygen", "Body temperature",
        "Soil pH", "Water pH", "Electrical conductivity", "Salinity", "Nitrogen", "Phosphorus", "Potassium", "Dissolved oxygen",
        "Oxidation-reduction potential", "Chemical oxygen demand", "Turbidity", "Nitrate", "Ammonium", "Biochemical oxygen demand", "Sunlight")
}
