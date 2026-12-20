package com.example.player.dsp

import java.util.Locale

data class TelemetrySnapshot(
    val timestampMs: Long,
    val scene: String,
    val abGainDb: Float,
    val crestInDb: Float,
    val crestOutDb: Float,
    val crestDropDb: Float,
    val truePeakDb: Float,
    val corrLr: Float,
    val stereoWidth: Float,
    val xtcUs: Float,
    val vocGate: Float,
    val harmonicity: Float,
    val speakerChange: Float,
    val cpuLoadPct: Float,
    val qualityTier: Int,
    val stemVoice: Float = 0f,
    val stemSfx: Float = 0f,
    val stemMusic: Float = 0f,
    val stemAmb: Float = 0f,
    val neuralBackend: String = "",
    val neuralInferenceUs: Long = 0L,
)

/**
 * Thread-safe fixed-capacity ring buffer logging 1 Hz DSP telemetry for zero-permission SAF CSV export.
 */
class TelemetryCsvLogger(private val capacity: Int = 3600) {
    private val buffer = arrayOfNulls<TelemetrySnapshot>(capacity)
    private var head = 0
    private var count = 0

    @Synchronized
    fun append(snapshot: TelemetrySnapshot) {
        buffer[head] = snapshot
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    @Synchronized
    fun size(): Int = count

    @Synchronized
    fun clear() {
        buffer.fill(null)
        head = 0
        count = 0
    }

    companion object {
        const val CSV_HEADER =
            "timestamp_ms,scene,ab_gain_db,crest_in_db,crest_out_db,crest_drop_db,true_peak_db," +
                "corr_lr,stereo_width,xtc_us,voc_gate,harmonicity,speaker_change,cpu_load_pct,quality_tier"
    }

    @Synchronized
    fun toCsv(): String {
        val sb = StringBuilder(count * 96 + 160)
        sb.append(CSV_HEADER).append('\n')
        val start = if (count == capacity) head else 0
        for (i in 0 until count) {
            val row = buffer[(start + i) % capacity] ?: continue
            val safeScene = "\"" + row.scene.replace("\"", "\"\"") + "\""
            sb.append(row.timestampMs).append(',')
                .append(safeScene).append(',')
                .append(fmt(row.abGainDb)).append(',')
                .append(fmt(row.crestInDb)).append(',')
                .append(fmt(row.crestOutDb)).append(',')
                .append(fmt(row.crestDropDb)).append(',')
                .append(fmt(row.truePeakDb)).append(',')
                .append(fmt(row.corrLr)).append(',')
                .append(fmt(row.stereoWidth)).append(',')
                .append(fmt(row.xtcUs)).append(',')
                .append(fmt(row.vocGate)).append(',')
                .append(fmt(row.harmonicity)).append(',')
                .append(fmt(row.speakerChange)).append(',')
                .append(fmt(row.cpuLoadPct)).append(',')
                .append(row.qualityTier).append('\n')
        }
        return sb.toString()
    }

    private fun fmt(value: Float): String = String.format(Locale.US, "%.3f", value)
}
