package com.topstep.wearkit.sample.data.ecg

import com.topstep.wearkit.base.model.data.EcgMeasureEvent
import com.topstep.wearkit.base.model.data.EcgSummary
import com.topstep.wearkit.sample.entity.EcgReportEntity
import java.util.UUID

/**
 * 心电测量会话内存累加器：收集波形 / 导联 / 指标时间线，完成后生成 [EcgReportEntity]。
 */
class EcgMeasureSession(
    val reportId: String = UUID.randomUUID().toString(),
    val startTimeMs: Long = System.currentTimeMillis(),
) {
    var samplingRate: Int = 0
        private set
    var expectedDurationSec: Int = 0
        private set

    private val samples = ArrayList<Int>(8192)
    private val leadTimeline = ArrayList<LeadPoint>()
    private val metricsTimeline = ArrayList<MetricsPoint>()
    private val progressTimeline = ArrayList<Int>()

    var summary: EcgSummary? = null
        private set
    var failedReasonCode: Int? = null
        private set

    fun onEvent(event: EcgMeasureEvent) {
        when (event) {
            is EcgMeasureEvent.Started -> {
                samplingRate = event.samplingRate
                expectedDurationSec = event.expectedDurationSec
            }
            is EcgMeasureEvent.Waveform -> {
                val incoming = event.samples
                samples.ensureCapacity(samples.size + incoming.size)
                for (i in incoming.indices) {
                    samples.add(incoming[i])
                }
            }
            is EcgMeasureEvent.LeadContact -> {
                leadTimeline.add(LeadPoint(event.sampleIndex, event.contacted))
            }
            is EcgMeasureEvent.Metrics -> {
                metricsTimeline.add(
                    MetricsPoint(
                        sampleIndex = event.sampleIndex,
                        heartRate = event.heartRate,
                        qtc = event.qtc,
                        rmssd = event.rmssd,
                        sdnn = event.sdnn,
                        hrv = event.hrv,
                    )
                )
            }
            is EcgMeasureEvent.Progress -> {
                progressTimeline.add(event.percent)
            }
            is EcgMeasureEvent.Completed -> {
                summary = event.summary
            }
            is EcgMeasureEvent.Failed -> {
                failedReasonCode = event.reasonCode
            }
        }
    }

    fun getSamples(): List<Int> = samples.toList()

    fun getLeadTimeline(): List<LeadPoint> = leadTimeline.toList()

    fun getMetricsTimeline(): List<MetricsPoint> = metricsTimeline.toList()

    /** 仅在 Completed 且 summary != null（新版心电）时可生成报告实体；老心电兼容模式 summary 为 null 返回 null。 */
    fun toReportEntityOrNull(): EcgReportEntity? {
        val s = summary ?: return null
        val timeMs = if (s.startTimestampSeconds > 0L) s.startTimestampSeconds * 1000L else startTimeMs
        val rate = if (s.samplingRate > 0) s.samplingRate else samplingRate
        return EcgReportEntity(
            reportId = reportId,
            timeMs = timeMs,
            samplingRate = rate,
            expectedDurationSec = expectedDurationSec,
            avgHr = s.avgHr,
            maxHr = s.maxHr,
            minHr = s.minHr,
            actualDurationSec = s.actualDurationSec,
            qtc = s.qtc,
            rmssd = s.rmssd,
            qrsAmplitudeMv = s.qrsAmplitudeMv,
            qrsDurationMs = s.qrsDurationMs,
            hrZoneNormalPct = s.hrZoneNormalPct,
            hrZoneFastPct = s.hrZoneFastPct,
            hrZoneSlowPct = s.hrZoneSlowPct,
            samples = samples.toList(),
        )
    }

    data class LeadPoint(val sampleIndex: Int, val contacted: Boolean)

    data class MetricsPoint(
        val sampleIndex: Int,
        val heartRate: Int?,
        val qtc: Int?,
        val rmssd: Int?,
        val sdnn: Int? = null,
        val hrv: Int? = null,
    )
}
