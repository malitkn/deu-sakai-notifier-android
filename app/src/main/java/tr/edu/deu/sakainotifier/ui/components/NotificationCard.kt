package tr.edu.deu.sakainotifier.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tr.edu.deu.sakainotifier.data.model.SakaiAccount
import tr.edu.deu.sakainotifier.data.model.SakaiNotification

data class AccountBadgeTheme(
    val badgeBg: Color,
    val badgeText: Color,
    val cardBorder: Color
)

@Composable
fun accountBadgeThemeFor(accountIndex: Int): AccountBadgeTheme {
    val cs = MaterialTheme.colorScheme
    val themes = listOf(
        AccountBadgeTheme(cs.primaryContainer, cs.onPrimaryContainer, cs.primary),
        AccountBadgeTheme(cs.secondaryContainer, cs.onSecondaryContainer, cs.secondary),
        AccountBadgeTheme(cs.tertiaryContainer, cs.onTertiaryContainer, cs.tertiary),
        AccountBadgeTheme(cs.surfaceVariant, cs.onSurfaceVariant, cs.outline)
    )
    val safeIndex = if (accountIndex >= 0) accountIndex else 0
    return themes[safeIndex % themes.size]
}

@Composable
fun NotificationItemCard(
    notif: SakaiNotification,
    registeredAccounts: List<SakaiAccount>,
    onShowDetail: () -> Unit = {},
    onOpenUrl: (String) -> Unit
) {
    val rawUsername = notif.accountUsername.orEmpty()
    val shortUser = if (rawUsername.isNotBlank()) {
        rawUsername.substringBefore("@").trim()
    } else {
        registeredAccounts.firstOrNull()?.shortUsername ?: "Öğrenci"
    }

    val accountIndex = registeredAccounts.indexOfFirst {
        it.shortUsername.equals(shortUser, ignoreCase = true) ||
            it.username.equals(rawUsername, ignoreCase = true)
    }.let { if (it >= 0) it else 0 }

    val currentTheme = accountBadgeThemeFor(accountIndex)
    var isExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onShowDetail() },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        ),
        border = BorderStroke(1.2.dp, currentTheme.cardBorder.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header Row: Prominent Account Badge, Mail Badge & Date
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = currentTheme.badgeBg,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, currentTheme.cardBorder.copy(alpha = 0.7f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text("🎓", fontSize = 12.sp)
                            Text(
                                text = "Öğrenci: $shortUser",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = currentTheme.badgeText
                            )
                        }
                    }

                    if (notif.isEmail) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("✉️", fontSize = 11.sp)
                                Text(
                                    text = "Öğrenci Maili",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }

                notif.publishedAt?.let { dateStr ->
                    Text(
                        text = "📅 ${SakaiNotification.formatPublishedDate(dateStr) ?: dateStr}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
            }

            // Subtitle: Sender (for email) or Course Name (for Sakai)
            if (notif.isEmail) {
                notif.siteTitle?.let { senderName ->
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "👤 Gönderen: $senderName",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            } else {
                notif.siteTitle?.let { site ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "📚 $site",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            // Author / Tool enrichment line (when available)
            if (!notif.fromDisplayName.isNullOrBlank() || !notif.tool.isNullOrBlank()) {
                val metaParts = listOfNotNull(
                    notif.fromDisplayName?.takeIf { it.isNotBlank() }?.let { "👤 $it" },
                    notif.tool?.takeIf { it.isNotBlank() }?.let { "🛠️ $it" }
                )
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" • "),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Title
            Text(
                text = notif.title,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurface
            )

            // Body with Expand / Collapse
            notif.body?.let { bodyText ->
                val isLong = bodyText.length > 180 || bodyText.lines().size > 4
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = bodyText,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp,
                        maxLines = if (isExpanded) Int.MAX_VALUE else 4
                    )
                    if (isLong) {
                        Text(
                            text = if (isExpanded) "▲ Daha Az Göster" else "▼ Tamamını Oku (Daha Fazla Göster)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { isExpanded = !isExpanded }
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            }

            // Link Action (Always fallback to portal/webmail if null or blank)
            val effectiveUrl = notif.url?.takeIf { it.isNotBlank() } ?: if (notif.isEmail) {
                "https://ogrmail.deu.edu.tr/"
            } else {
                "https://online.deu.edu.tr/portal"
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📄 Detay & Ekler",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable { onShowDetail() }
                        .padding(vertical = 2.dp)
                )
                Text(
                    text = if (notif.isEmail) "Webmail'e Git ↗" else "Duyuruyu Aç ↗",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable { onOpenUrl(effectiveUrl) }
                        .padding(vertical = 2.dp)
                )
            }
        }
    }
}
