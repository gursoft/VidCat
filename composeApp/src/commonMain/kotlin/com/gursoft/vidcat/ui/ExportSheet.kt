package com.gursoft.vidcat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.unit.dp
import com.gursoft.vidcat.engine.AudioCache
import com.gursoft.vidcat.engine.ExportResult
import com.gursoft.vidcat.engine.ExportSettings
import com.gursoft.vidcat.engine.Exporter
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.model.displayName
import com.gursoft.vidcat.model.formatShort
import com.gursoft.vidcat.platform.Platform
import com.gursoft.vidcat.t
import com.gursoft.vidcat.Pro
import com.gursoft.vidcat.res.Res
import androidx.compose.foundation.clickable
import androidx.compose.runtime.LaunchedEffect
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private sealed interface Phase {
    data object Settings : Phase
    data object Running : Phase
    data class Done(val result: ExportResult) : Phase
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalResourceApi::class)
@Composable
fun ExportSheet(project: Project, platform: Platform, audio: AudioCache, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val resolver = LocalFontFamilyResolver.current
    val exporter = remember { Exporter(platform, audio, resolver) }
    var shortSide by remember { mutableStateOf(1080) }
    var fps by remember { mutableStateOf(if (!Pro.isPro && project.fps > 30) 30 else project.fps) }
    // Free exports carry a small VidCat mark.
    var watermark by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(Unit) {
        watermark = runCatching { Res.readBytes("drawable/watermark.png").decodeToImageBitmap() }.getOrNull()
    }
    var quality by remember { mutableStateOf(ExportSettings.Quality.Medium) }
    var phase by remember { mutableStateOf<Phase>(Phase.Settings) }
    var progress by remember { mutableFloatStateOf(0f) }
    var job by remember { mutableStateOf<Job?>(null) }

    val settings = ExportSettings(shortSide, fps, quality)
    val (w, h) = settings.size(project)
    val sizeMb = settings.bitrate(w, h) / 8.0 * project.durationMs / 1000.0 / 1_000_000.0 + project.durationMs / 1000.0 * 0.024

    ModalBottomSheet(
        onDismissRequest = { if (phase != Phase.Running) onDismiss() },
        sheetState = sheet,
        containerColor = Palette.Panel,
        contentColor = Palette.TextHi,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            when (val ph = phase) {
                Phase.Settings -> {
                    Text(t("Videoyu dışa aktar", "Export video"), style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${project.format.platform.displayName} ${project.format.label}, ${formatShort(project.durationMs)}. " +
                            t("Çıktı ${w}×${h}, yaklaşık ${sizeMb.roundToInt().coerceAtLeast(1)} MB", "Output ${w}×${h}, about ${sizeMb.roundToInt().coerceAtLeast(1)} MB"),
                        style = MaterialTheme.typography.bodyMedium, color = Palette.TextLo,
                    )
                    SectionLabel(t("Çözünürlük", "Resolution"))
                    ChoiceRow(listOf(480, 720, 1080, 1440, 2160), shortSide, { if (it == 2160) "4K" else if (it == 1440) "2K" else "${it}p" }, { shortSide = it }, pro = { it > 1080 })
                    SectionLabel(t("Kare hızı", "Frame rate"))
                    ChoiceRow(listOf(24, 25, 30, 50, 60), fps, { "$it fps" }, { fps = it }, pro = { it > 30 })
                    SectionLabel(t("Kalite", "Quality"))
                    ChoiceRow(ExportSettings.Quality.entries, quality, {
                        when (it) {
                            ExportSettings.Quality.Low -> t("Küçük dosya", "Smaller file")
                            ExportSettings.Quality.Medium -> t("Dengeli", "Balanced")
                            ExportSettings.Quality.High -> t("Yüksek", "High")
                        }
                    }, { quality = it }, pro = { it == ExportSettings.Quality.High })
                    if (!Pro.isPro) {
                        Text(
                            t("Ücretsiz sürümde videonun sağ alt köşesine küçük bir VidCat logosu eklenir. Pro ile logosuz aktar.", "Free exports get a small VidCat logo in the bottom-right corner. Go Pro to export without it."),
                            style = MaterialTheme.typography.bodySmall, color = Palette.TextLo,
                            modifier = Modifier.padding(top = 14.dp).clickable { Pro.openPaywall() },
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = {
                            phase = Phase.Running
                            progress = 0f
                            platform.setExporting(true)
                            job = scope.launch {
                                val result = try {
                                    exporter.export(project, settings, watermark.takeIf { !Pro.isPro }) { p -> scope.launch { progress = p } }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    ExportResult.Failed(e.message ?: e::class.simpleName ?: "error")
                                } finally {
                                    platform.setExporting(false)
                                }
                                phase = Phase.Done(result)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.Safelight, contentColor = Color.White),
                    ) { Text(t("Dışa aktar", "Export"), style = MaterialTheme.typography.labelLarge) }
                }
                Phase.Running -> {
                    Text(t("Dışa aktarılıyor", "Exporting"), style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t(
                            "${w}×${h}, $fps fps. Ekran bitene kadar açık kalır. Başka uygulamaya geçersen kısa bir süre daha devam eder; en sağlıklısı VidCat'i açık bırakmak.",
                            "${w}×${h}, $fps fps. The screen stays on until it's done. If you switch apps it keeps going for a short while; keeping VidCat open is safest.",
                        ),
                        style = MaterialTheme.typography.bodyMedium, color = Palette.TextLo,
                    )
                    Spacer(Modifier.height(24.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = Palette.Safelight, trackColor = Palette.Raised, strokeCap = StrokeCap.Round,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("${(progress * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = Palette.TextLo, modifier = Modifier.align(Alignment.End))
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(
                        onClick = { job?.cancel(); phase = Phase.Settings },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) { Text(t("Dışa aktarmayı iptal et", "Cancel export"), color = Palette.TextHi) }
                }
                is Phase.Done -> {
                    val r = ph.result
                    val ok = r !is ExportResult.Failed
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (ok) Palette.AudioLane else Palette.Safelight, modifier = Modifier.size(28.dp))
                        Text(if (ok) t("Dışa aktarıldı", "Exported") else t("Dışa aktarılamadı", "Export failed"), style = MaterialTheme.typography.titleLarge)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when (r) {
                            ExportResult.Saved -> t("Video galerinize kaydedildi.", "The video is in your gallery.")
                            is ExportResult.SavedNotInGallery -> t("Galeriye kaydedilemedi; dosya burada: ${r.path}", "Couldn't save to the gallery; the file is at ${r.path}")
                            is ExportResult.Failed -> t(
                                "Kodlayıcı bu ayarları kabul etmedi (${r.reason}). Daha düşük çözünürlük veya kare hızı deneyin.",
                                "The encoder rejected these settings (${r.reason}). Try a lower resolution or frame rate.",
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium, color = Palette.TextLo,
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = { if (ok) onDismiss() else phase = Phase.Settings },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.TextHi, contentColor = Palette.Slate),
                    ) { Text(if (ok) t("Bitti", "Done") else t("Ayarları değiştir", "Change settings"), style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
    }
}
