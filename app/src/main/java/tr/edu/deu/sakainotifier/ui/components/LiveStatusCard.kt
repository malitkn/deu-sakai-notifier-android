package tr.edu.deu.sakainotifier.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tr.edu.deu.sakainotifier.ui.theme.DeuSuccess
import tr.edu.deu.sakainotifier.ui.theme.DeuSuccessDark
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal fun formatIntervalEvery(minutes: Int): String {
    return if (minutes >= 60 && minutes % 60 == 0) {
        "${minutes / 60} saatte bir"
    } else {
        "$minutes dakikada bir"
    }
}

internal fun formatIntervalDuration(minutes: Int): String {
    return if (minutes >= 60 && minutes % 60 == 0) {
        "${minutes / 60} saat"
    } else {
        "$minutes dk"
    }
}

@Composable
fun LiveStatusHeader(
    isAnyActive: Boolean,
    isQuietHoursNow: Boolean,
    selectedInterval: Int,
    lastCheckTime: Long
) {
    val successColor = if (isSystemInDarkTheme()) DeuSuccessDark else DeuSuccess
    val quietBg = MaterialTheme.colorScheme.tertiaryContainer
    val quietFg = MaterialTheme.colorScheme.onTertiaryContainer

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = when {
                    isQuietHoursNow -> "Arka Plan Takibi Aktif (Gece Uykusunda)"
                    isAnyActive -> "Arka Plan Takibi Aktif"
                    else -> "Arka Plan Takibi Durduruldu"
                },
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = when {
                    isQuietHoursNow -> "🌙 00:00 - 05:00 saatleri arasında pil ve veri tasarrufu için kontroller duraklatıldı."
                    isAnyActive -> "Kayıtlı hesaplar her ${formatIntervalEvery(selectedInterval)} taranıyor."
                    else -> "Bildirimleri almak için aşağıdaki servisleri başlatın."
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = when {
                isQuietHoursNow -> quietBg
                isAnyActive -> successColor.copy(alpha = 0.15f)
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            border = BorderStroke(
                1.dp,
                when {
                    isQuietHoursNow -> quietFg.copy(alpha = 0.4f)
                    isAnyActive -> successColor.copy(alpha = 0.4f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                }
            )
        ) {
            Text(
                text = when {
                    isQuietHoursNow -> "🌙 GECE MODU"
                    isAnyActive -> "● ÇALIŞIYOR"
                    else -> "○ DURDURULDU"
                },
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = when {
                    isQuietHoursNow -> quietFg
                    isAnyActive -> successColor
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }

    val trLocale = Locale("tr", "TR")
    val nowMillis = System.currentTimeMillis()
    val lastCheckDisplay = if (lastCheckTime > 0L) {
        val diffMinutes = ((nowMillis - lastCheckTime) / (60 * 1000)).coerceAtLeast(0)
        val timeFormatted = SimpleDateFormat("HH:mm", trLocale).format(Date(lastCheckTime))
        when {
            diffMinutes == 0L -> "Az önce ($timeFormatted)"
            diffMinutes < 60L -> "$diffMinutes dk önce ($timeFormatted)"
            diffMinutes < 24 * 60L -> {
                val hours = diffMinutes / 60
                val remMin = diffMinutes % 60
                if (remMin == 0L) "$hours saat önce ($timeFormatted)" else "$hours sa $remMin dk önce ($timeFormatted)"
            }
            else -> {
                val days = diffMinutes / (24 * 60)
                val dateFormatted = SimpleDateFormat("dd.MM HH:mm", trLocale).format(Date(lastCheckTime))
                "$days gün önce ($dateFormatted)"
            }
        }
    } else {
        "Henüz kontrol edilmedi"
    }

    val nextCheckDisplay = when {
        !isAnyActive -> "—"
        isQuietHoursNow -> "05:00 (Gece Sessizliği)"
        lastCheckTime > 0L -> {
            val nextEstimatedMillis = lastCheckTime + selectedInterval.toLong() * 60L * 1000L
            if (nextEstimatedMillis > nowMillis) {
                val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
                val nextCal = Calendar.getInstance().apply { timeInMillis = nextEstimatedMillis }
                val sameDay = nowCal.get(Calendar.YEAR) == nextCal.get(Calendar.YEAR) &&
                    nowCal.get(Calendar.DAY_OF_YEAR) == nextCal.get(Calendar.DAY_OF_YEAR)
                val pattern = if (sameDay) "HH:mm" else "dd.MM HH:mm"
                "~" + SimpleDateFormat(pattern, trLocale).format(Date(nextEstimatedMillis))
            } else {
                "Kısa süre içinde"
            }
        }
        else -> "~${formatIntervalDuration(selectedInterval)} sonra"
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("🕒", fontSize = 13.sp)
                Column {
                    Text(
                        text = "Son Kontrol",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                    Text(
                        text = lastCheckDisplay,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("⏳", fontSize = 13.sp)
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Sonraki Tahmini",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                    Text(
                        text = nextCheckDisplay,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            isQuietHoursNow -> quietFg
                            isAnyActive -> successColor
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}
