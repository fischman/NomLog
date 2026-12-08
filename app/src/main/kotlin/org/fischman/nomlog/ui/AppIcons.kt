package org.fischman.nomlog.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's icons, 24 × 24, as SVG path data. All but the camera and the barcode are from Google's Material Design icons (the
 * "materialicons" style, Apache License 2.0, credited on the About screen); each one's comment links the file its
 * path is copied from.
 */
object AppIcons {
    // https://github.com/google/material-design-icons/blob/10ecc14/src/content/add_circle/materialicons/24px.svg
    val AddCircle = icon(
        "AddCircle",
        "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm5 11h-4v4h-2v-4H7v-2h4V7h2v4h4v2z",
    )

    // https://github.com/google/material-design-icons/blob/10ecc14/src/navigation/arrow_drop_down/materialicons/24px.svg
    val ArrowDropDown = icon("ArrowDropDown", "M7 10l5 5 5-5z")

    // https://github.com/google/material-design-icons/blob/10ecc14/src/content/content_copy/materialicons/24px.svg
    val ContentCopy = icon(
        "ContentCopy",
        "M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z",
    )

    // https://github.com/google/material-design-icons/blob/10ecc14/src/action/date_range/materialicons/24px.svg
    val DateRange = icon(
        "DateRange",
        "M9 11H7v2h2v-2zm4 0h-2v2h2v-2zm4 0h-2v2h2v-2zm2-7h-1V2h-2v2H8V2H6v2H5c-1.11 0-1.99.9-1.99 2L3 20c0 1.1.89 2 2 2h14" +
            "c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 16H5V9h14v11z",
    )

    // https://github.com/google/material-design-icons/blob/10ecc14/src/navigation/more_vert/materialicons/24px.svg
    val MoreVert = icon(
        "MoreVert",
        "M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z",
    )

    /** Drawn for NomLog. A camera: a body with a raised top, and a ring for the lens (a hole with a disc in it). */
    val Camera = icon(
        "Camera",
        "M9,3 L15,3 L17,5 L20,5 C21.1,5,22,5.9,22,7 L22,19 C22,20.1,21.1,21,20,21 L4,21 C2.9,21,2,20.1,2,19 L2,7 " +
            "C2,5.9,2.9,5,4,5 L7,5 Z M12,8 A5,5,0,1,1,11.99,8 Z M12,10 A3,3,0,1,0,12.01,10 Z",
        PathFillType.EvenOdd,
    )

    /** Drawn for NomLog. A barcode: bars of three widths. */
    val Barcode = icon(
        "Barcode",
        "M2,5h2v14h-2z M5,5h1v14h-1z M7,5h2v14h-2z M10,5h1v14h-1z M12,5h3v14h-3z M16,5h1v14h-1z M18,5h1v14h-1z " +
            "M20,5h2v14h-2z",
    )

    // Black, which Icon tints.
    private fun icon(name: String, path: String, fillType: PathFillType = PathFillType.NonZero) =
        ImageVector.Builder("nomlog.$name", 24.dp, 24.dp, 24f, 24f)
            .addPath(addPathNodes(path), fillType, fill = SolidColor(Color.Black))
            .build()
}
