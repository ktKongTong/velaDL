package dev.koft.veladl.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp

/**
 * Theme-aware empty state illustrations built from Material colorScheme roles.
 *
 * Unlike static XML vectors with hardcoded hex fills, these map each tonal layer to the active
 * theme's semantic roles so they follow preset colors, dynamic color, wallpaper-derived seed and
 * light/dark mode.
 */
internal fun emptyIllustrationImageVector(kind: EmptyIllustrationKind, colors: ColorScheme): ImageVector {
    val palette = EmptyIllustrationPalette(colors)
    return ImageVector.Builder(
        name = "EmptyIllustration.${kind.name}",
        defaultWidth = 160.dp,
        defaultHeight = 160.dp,
        viewportWidth = 160f,
        viewportHeight = 160f,
    ).apply {
        when (kind) {
            EmptyIllustrationKind.SearchReady -> buildSearchReady(palette)
            EmptyIllustrationKind.SearchNone -> buildSearchNone(palette)
            EmptyIllustrationKind.Download -> buildDownload(palette)
            EmptyIllustrationKind.Filter -> buildFilter(palette)
        }
    }.build()
}

private class EmptyIllustrationPalette(colors: ColorScheme) {
    val shadow = colors.outlineVariant.copy(alpha = 0.45f)
    val paper = colors.surfaceContainerLowest
    val paperBorder = colors.primary.copy(alpha = 0.45f)
    val surfaceTint = colors.primaryContainer.copy(alpha = 0.80f)
    val surfaceTintSoft = colors.primaryContainer.copy(alpha = 0.55f)
    val primary = colors.primary
    val primaryDeep = colors.onPrimaryContainer
    val onPrimary = colors.onPrimary
    val accentMid = colors.primary.copy(alpha = 0.70f)
    val accentLight = colors.primary.copy(alpha = 0.45f)
    val accentLighter = colors.primary.copy(alpha = 0.35f)
    val accentFaint = colors.primary.copy(alpha = 0.25f)
    val tertiaryAccent = colors.tertiary
}

private fun ImageVector.Builder.buildSearchReady(p: EmptyIllustrationPalette) {
    pathFill("M24,134 C24,128 46,125 74,125 C102,125 122,128 122,134 C122,140 100,142 72,142 C44,142 24,140 24,134 Z", p.shadow)

    group(rotate = -8f, pivotX = 68f, pivotY = 74f) {
        pathFillStroke(
            "M32,28 L96,28 C99,28 101,30 101,33 L101,114 C101,117 99,119 96,119 L32,119 C29,119 27,117 27,114 L27,33 C27,30 29,28 32,28 Z",
            fill = p.paper,
            stroke = p.paperBorder,
            strokeWidth = 2.4f,
        )
        pathFill(
            "M35,36 L62,36 C64,36 65,37 65,39 L65,70 C65,72 64,73 62,73 L35,73 C33,73 32,72 32,70 L32,39 C32,37 33,36 35,36 Z",
            p.surfaceTint,
        )
        pathFill("M45,49 L56,55 L45,61 Z", p.primary)
        pathStroke("M40,85 L86,85", p.primary, 4f)
        pathStroke("M40,96 L74,96", p.accentLight, 3.5f)
        pathStroke("M40,107 L62,107", p.accentFaint, 3.5f)
    }

    pathFillStroke(
        "M 71.0,92.0 a 27.0,27.0 0 1,0 54.0,0 a 27.0,27.0 0 1,0 -54.0,0 Z",
        fill = p.surfaceTint.copy(alpha = 0.92f),
        stroke = p.primary,
        strokeWidth = 6.5f,
        fillAlpha = 0.92f,
    )
    pathStroke("M84,86 C85,80 90,76 96,77", p.onPrimary, 4f)
    pathStroke("M117,112 L134,129", p.primary, 10f)
    pathFill(
        "M82,26 L126,26 C129,26 131,28 131,31 L131,44 C131,47 129,49 126,49 L92,49 L84,55 L85,49 L82,49 C79,49 77,47 77,44 L77,31 C77,28 79,26 82,26 Z",
        p.primary,
    )
    pathStroke("M88,37 L120,37", p.onPrimary, 3f)
}

private fun ImageVector.Builder.buildSearchNone(p: EmptyIllustrationPalette) {
    pathFill("M28,134 C28,128 52,125 80,125 C108,125 132,128 132,134 C132,140 108,143 80,143 C52,143 28,140 28,134 Z", p.shadow)
    pathFill("M44,68 L24,52 L52,42 L70,60 Z", p.surfaceTintSoft)
    pathFill("M104,68 L126,52 L100,42 L82,60 Z", p.surfaceTintSoft)
    pathFill("M44,66 L112,66 L100,92 L56,92 Z", p.surfaceTint)
    pathFillStroke(
        "M 63.0,76.0 a 15.0,15.0 0 1,0 30.0,0 a 15.0,15.0 0 1,0 -30.0,0 Z",
        fill = p.paper,
        stroke = p.paperBorder,
        strokeWidth = 4f,
    )
    pathStroke("M72,76 L84,76", p.accentLight, 2.5f)
    pathFill("M42,88 L114,88 L120,124 C120.5,127 118,129 115,129 L43,129 C40,129 38,127 38,124 Z", p.primary)
    pathFill("M42,88 L78,98 L78,129 L43,129 C40,129 38,127 38,124 Z", p.primaryDeep)
    pathFill("M70,94 L84,96 L84,110 L70,108 Z", p.accentMid)
    pathFill("M 118.5,98.0 a 3.5,3.5 0 1,0 7.0,0 a 3.5,3.5 0 1,0 -7.0,0 Z", p.accentLight)
    pathStroke("M30,100 L35,96 M26,110 L33,110", p.accentLight, 3f)
}

private fun ImageVector.Builder.buildDownload(p: EmptyIllustrationPalette) {
    pathFill("M28,130 C28,124 50,121 80,121 C110,121 132,124 132,130 C132,136 110,139 80,139 C50,139 28,136 28,130 Z", p.shadow)

    group(rotate = -10f, pivotX = 80f, pivotY = 52f) {
        pathFillStroke(
            "M53,18 L107,18 C110,18 112,20 112,23 L112,77 C112,80 110,82 107,82 L53,82 C50,82 48,80 48,77 L48,23 C48,20 50,18 53,18 Z",
            fill = p.paper,
            stroke = p.paperBorder,
            strokeWidth = 2.2f,
            strokeLineJoin = StrokeJoin.Round,
        )
        pathStroke(
            "M67,38 L67,47 C67,54 73,59 80,59 C87,59 93,54 93,47 L93,38",
            p.primary,
            5.5f,
        )
        pathFill("M63,33 L71,33 L71,40 L63,40 Z", p.primary)
        pathFill("M89,33 L97,33 L97,40 L89,40 Z", p.primary)
        pathStroke("M61,67 L99,67", p.accentLighter, 3f)
    }

    pathStroke("M30,42 L38,42 M26,55 L35,55 M30,68 L37,68", p.accentLight, 3f)
    pathFill("M30,96 L40,76 L120,76 L130,96 Z", p.surfaceTint)
    pathFill("M38,95 L45,82 L115,82 L122,95 Z", p.surfaceTintSoft)
    pathFill(
        "M30,96 L58,96 C60,104 66,108 80,108 C94,108 100,104 102,96 L130,96 L124,123 C123,127 120,129 116,129 L44,129 C40,129 37,127 36,123 Z",
        p.primary,
    )
    pathStroke("M44,119 L116,119", p.accentMid, 2f)
    pathFill("M 120.0,40.0 a 4.0,4.0 0 1,0 8.0,0 a 4.0,4.0 0 1,0 -8.0,0 Z", p.accentLight)
    pathStroke("M124,50 L124,56 M121,53 L127,53", p.accentLight, 3f)
}

private fun ImageVector.Builder.buildFilter(p: EmptyIllustrationPalette) {
    pathFill("M30,133 C30,128 52,125 80,125 C108,125 130,128 130,133 C130,138 108,141 80,141 C52,141 30,138 30,133 Z", p.shadow)
    pathFillStroke(
        "M36,34 L124,34 L90,78 L90,112 C90,115 88,117 85,118 L75,121 C72,122 70,120 70,117 L70,78 Z",
        fill = p.surfaceTint,
        stroke = p.primary,
        strokeWidth = 4f,
        strokeLineJoin = StrokeJoin.Round,
    )
    pathFill("M42,42 L118,42 L106,56 L54,56 Z", p.primary)
    pathStroke("M64,64 L96,64", p.accentMid, 3.5f)
    pathFill("M 77.0,131.0 a 3.0,3.0 0 1,0 6.0,0 a 3.0,3.0 0 1,0 -6.0,0 Z", p.accentLighter)
    pathStroke("M62,133 L68,133 M92,133 L98,133", p.accentLighter, 2.5f)
    pathFill("M 48.0,22.0 a 4.0,4.0 0 1,0 8.0,0 a 4.0,4.0 0 1,0 -8.0,0 Z", p.tertiaryAccent)
    pathFill("M 76.5,20.0 a 3.5,3.5 0 1,0 7.0,0 a 3.5,3.5 0 1,0 -7.0,0 Z", p.accentLighter)
    pathFill("M 104.0,22.0 a 4.0,4.0 0 1,0 8.0,0 a 4.0,4.0 0 1,0 -8.0,0 Z", p.tertiaryAccent)
}

private fun ImageVector.Builder.pathFill(data: String, color: Color, fillAlpha: Float = 1f) {
    addPath(
        pathData = PathParser().parsePathString(data).toNodes(),
        pathFillType = PathFillType.NonZero,
        fill = SolidColor(color),
        fillAlpha = fillAlpha,
    )
}

private fun ImageVector.Builder.pathStroke(
    data: String,
    color: Color,
    strokeWidth: Float,
    strokeLineCap: StrokeCap = StrokeCap.Round,
    strokeLineJoin: StrokeJoin = StrokeJoin.Miter,
) {
    addPath(
        pathData = PathParser().parsePathString(data).toNodes(),
        stroke = SolidColor(color),
        strokeLineWidth = strokeWidth,
        strokeLineCap = strokeLineCap,
        strokeLineJoin = strokeLineJoin,
    )
}

private fun ImageVector.Builder.pathFillStroke(
    data: String,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
    fillAlpha: Float = 1f,
    strokeLineCap: StrokeCap = StrokeCap.Butt,
    strokeLineJoin: StrokeJoin = StrokeJoin.Miter,
) {
    addPath(
        pathData = PathParser().parsePathString(data).toNodes(),
        pathFillType = PathFillType.NonZero,
        fill = SolidColor(fill),
        fillAlpha = fillAlpha,
        stroke = SolidColor(stroke),
        strokeLineWidth = strokeWidth,
        strokeLineCap = strokeLineCap,
        strokeLineJoin = strokeLineJoin,
    )
}
