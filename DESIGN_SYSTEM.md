# DESIGN_SYSTEM.md — DEU Sakai Notifier Android

## 1. Visual Identity & Color Tokens (Material 3 Light & Dark)

All UI surfaces, badges, and status cards **MUST** use `MaterialTheme.colorScheme` semantic tokens defined in `ui/theme/Color.kt` and `ui/theme/Theme.kt`. Hardcoded light-mode pastel hex values (`0xFFE8F5E9`, `0xFFFEF3C7`, etc.) are prohibited so that Dark Mode maintains >= 4.5:1 WCAG AA contrast.

### Primary Brand Palette
| Token | Light Mode | Dark Mode | Usage |
| :--- | :--- | :--- | :--- |
| `primary` | `DeuBlue` (`#005691`) | `DeuAccent` (`#00A3E0`) | Primary buttons, active switches, links |
| `secondary` | `DeuAccent` (`#00A3E0`) | `DeuBlue` (`#005691`) | Secondary accents, badges |
| `tertiary` | `DeuNavy` (`#002B49`) | `DeuNavy` (`#002B49`) | Institutional header & deep accents |
| `background` | `DeuBackground` (`#F7F9FC`) | M3 Dark Surface | Root scaffold background |
| `surface` | `DeuSurface` (`#FFFFFF`) | M3 Dark Surface | Sheets, dialogs, elevated cards |

### Semantic Status & Badge Mapping
| State / Category | Container Token | Content Token |
| :--- | :--- | :--- |
| **Active / Success** | `primaryContainer` | `onPrimaryContainer` |
| **Quiet Hours / Secondary** | `tertiaryContainer` | `onTertiaryContainer` |
| **Warning / Email Badge** | `secondaryContainer` | `onSecondaryContainer` |
| **Error / Failed Grade** | `errorContainer` | `onErrorContainer` |
| **Neutral Card** | `surfaceVariant` (alpha `0.45f`) | `onSurfaceVariant` |

## 2. Typography & Spacing Rhythm
- **Screen Padding:** `16.dp` horizontal, `16.dp` vertical item spacing in `LazyColumn`.
- **Card Radius:** `12.dp` (`RoundedCornerShape(12.dp)`).
- **Badge Radius:** `6.dp`–`8.dp`.
- **Typography:** Material 3 `headlineSmall` (screen title), `titleMedium` / `titleSmall` (card headers), `bodyMedium` (body text), `labelMedium` / `labelSmall` (badges and timestamps).

## 3. Component Architecture (`ui/components/`)
- `LiveStatusCard.kt`: Real-time monitoring status, last sync timestamp, next scheduled check, and 00:00–05:00 Night Quiet Hours indicator.
- `AccountManagementSection.kt`: Multi-account (ÇAP) list, credential editor, and connection test controls.
- `GradesSection.kt`: OBS/DEBİS grade monitoring toggle, sync trigger, and expandable per-course grade cards.
- `BatteryGuideCard.kt`: OEM battery optimization, Xiaomi Autostart, and Android 11+ hibernation shortcuts.
- `NotificationCard.kt`: Unified Sakai & Webmail notification card with account-scoped `MaterialTheme.colorScheme` badges.
- `NotificationDetailSheet.kt`: `ModalBottomSheet` displaying full announcement body, author (`fromDisplayName`), tool/event metadata, and `DownloadManager` attachment rows.
