package cc.machado.audioblackbox.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * Shared layout tokens for the app's three top-level screens (Dashboard, Gallery, Settings --
 * issue #221).
 *
 * Before this, each screen carried its own private literal: `DashboardScreen.kt` had a
 * `DASHBOARD_PADDING` constant, `SettingsScreen.kt` repeated the same `24.dp` as a bare literal,
 * and `GalleryScreen.kt` used a different number outright (`16.dp` gutter, `12.dp` section
 * spacing, `16.dp` card radius). Nothing forced the three to agree, which is exactly how Gallery
 * drifted. These are the single source of truth all three screens read from now.
 */

/** Outer gutter applied around each screen's top-level scrollable content column. */
val SCREEN_GUTTER = 16.dp

/** Vertical spacing between a screen's top-level sections (header, cards, notices). */
val SECTION_SPACING = 16.dp

/**
 * Corner radius scale from `docs/design/index.html` (the design system's source of truth,
 * not the Compose code) -- named after that file's own custom-property names so the mapping stays
 * auditable. Neither Dashboard/Settings' pre-#221 `20.dp` section-card radius nor Gallery's
 * pre-#221 `16.dp` card radius appears anywhere in this scale; those were replaced by [RADIUS_LG]
 * in #226. AB-2412-01 uses the shared v3 chassis [RADIUS_SM] for section cards.
 */
val RADIUS_RIVET = 4.dp
val RADIUS_SM = 8.dp
val RADIUS_MD = 14.dp
val RADIUS_LG = 14.dp
val RADIUS_FULL = 4.dp

/** Section cards use the v3 chassis corner, `--radius-sm`. */
val CARD_SHAPE = RoundedCornerShape(RADIUS_SM)

/** Inner padding applied to the content of a screen's section-level cards. */
val CARD_INNER_PADDING = 16.dp
