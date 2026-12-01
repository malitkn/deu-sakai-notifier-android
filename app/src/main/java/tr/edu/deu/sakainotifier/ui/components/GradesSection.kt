package tr.edu.deu.sakainotifier.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tr.edu.deu.sakainotifier.data.model.CourseGrade
import tr.edu.deu.sakainotifier.data.model.SakaiAccount
import tr.edu.deu.sakainotifier.ui.theme.DeuSuccess
import tr.edu.deu.sakainotifier.ui.theme.DeuSuccessDark

fun canAccountLoginToObs(acc: SakaiAccount): Boolean {
    return !acc.emailAddress.isNullOrBlank() || acc.shortUsername.any { !it.isDigit() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GradesSummarySection(
    registeredAccounts: List<SakaiAccount>,
    savedDebisGradesByAccount: Map<String, List<CourseGrade>>,
    totalSavedDebisGrades: Int,
    selectedGradeAccountFilter: String?,
    onSelectAccountFilter: (String?) -> Unit,
    isSyncingDebisGrades: Boolean,
    onRefreshGrades: () -> Unit,
    onTestGradeNotification: () -> Unit = {}
) {
    val activeGradeAccountFilter = selectedGradeAccountFilter?.takeIf { filterUser ->
        registeredAccounts.any { it.username.equals(filterUser, ignoreCase = true) }
    }
    val accountsToDisplay = if (activeGradeAccountFilter == null) {
        registeredAccounts
    } else {
        registeredAccounts.filter { it.username.equals(activeGradeAccountFilter, ignoreCase = true) }
    }
    val successColor = if (isSystemInDarkTheme()) DeuSuccessDark else DeuSuccess

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📋 Kayıtlı DEBİS / OBS Ders Notları",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onTestGradeNotification,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "🧪 Test",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    TextButton(
                        onClick = onRefreshGrades,
                        enabled = !isSyncingDebisGrades,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (isSyncingDebisGrades) "Yenileniyor..." else "🔄 Yenile",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (registeredAccounts.size > 1) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = activeGradeAccountFilter == null,
                        onClick = { onSelectAccountFilter(null) },
                        label = { Text("Tümü ($totalSavedDebisGrades)", fontSize = 11.sp) }
                    )
                    registeredAccounts.forEach { acc ->
                        val accCount = savedDebisGradesByAccount[acc.username]?.size ?: 0
                        val isAccSelected = activeGradeAccountFilter?.equals(acc.username, ignoreCase = true) == true
                        FilterChip(
                            selected = isAccSelected,
                            onClick = {
                                onSelectAccountFilter(if (isAccSelected) null else acc.username)
                            },
                            label = { Text("🎓 ${acc.shortUsername} ($accCount)", fontSize = 11.sp) }
                        )
                    }
                }
            }

            accountsToDisplay.forEachIndexed { displayIdx, acc ->
                val accountIndex = registeredAccounts.indexOfFirst {
                    it.username.equals(acc.username, ignoreCase = true)
                }.let { if (it >= 0) it else 0 }
                val accTheme = accountBadgeThemeFor(accountIndex)
                val accGrades = savedDebisGradesByAccount[acc.username].orEmpty()
                val emailPrefix = acc.emailAddress
                    ?.substringBefore("@")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && !it.equals(acc.shortUsername, ignoreCase = true) }
                val accountLabel = buildString {
                    append("🎓 Öğrenci: ${acc.shortUsername}")
                    if (emailPrefix != null) append(" ($emailPrefix)")
                    append(" • ${accGrades.size} Ders")
                }

                if (displayIdx > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = accTheme.badgeBg,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, accTheme.cardBorder.copy(alpha = 0.7f))
                    ) {
                        Text(
                            text = accountLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = accTheme.badgeText,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }

                    when {
                        !canAccountLoginToObs(acc) -> {
                            Text(
                                text = "⚠️ OBS girişi için bu hesabın '✏️ Düzenle' bölümünden öğrenci e-postasını (ad.soyad@ogr.deu.edu.tr) ekleyin.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        accGrades.isEmpty() -> {
                            Text(
                                text = "Henüz ders notu çekilmedi. '🔄 Yenile' butonuna dokunun.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        else -> {
                            accGrades.forEach { grade ->
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = grade.courseName,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = grade.formatEvaluationsSummary(),
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (!grade.letterGrade.isNullOrBlank()) {
                                        val isFailed = grade.status == "K"
                                        Surface(
                                            color = if (isFailed) {
                                                MaterialTheme.colorScheme.errorContainer
                                            } else {
                                                successColor.copy(alpha = 0.15f)
                                            },
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = grade.letterGrade,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp,
                                                color = if (isFailed) {
                                                    MaterialTheme.colorScheme.onErrorContainer
                                                } else {
                                                    successColor
                                                },
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
