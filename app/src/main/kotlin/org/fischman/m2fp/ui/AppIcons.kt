package org.fischman.m2fp.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's icons, 24 × 24, as SVG path data. All but the camera are from Google's Material Design icons (the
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

    // https://github.com/google/material-design-icons/blob/10ecc14/src/action/date_range/materialicons/24px.svg
    val DateRange = icon(
        "DateRange",
        "M9 11H7v2h2v-2zm4 0h-2v2h2v-2zm4 0h-2v2h2v-2zm2-7h-1V2h-2v2H8V2H6v2H5c-1.11 0-1.99.9-1.99 2L3 20c0 1.1.89 2 2 2h14" +
            "c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 16H5V9h14v11z",
    )

    // https://github.com/google/material-design-icons/blob/10ecc14/src/action/settings/materialicons/24px.svg
    val Settings = icon(
        "Settings",
        "M19.14,12.94c0.04-0.3,0.06-0.61,0.06-0.94c0-0.32-0.02-0.64-0.07-0.94l2.03-1.58c0.18-0.14,0.23-0.41,0.12-0.61 " +
            "l-1.92-3.32c-0.12-0.22-0.37-0.29-0.59-0.22l-2.39,0.96c-0.5-0.38-1.03-0.7-1.62-0.94L14.4,2.81c-0.04-0.24-0.24-0.41-0.48-0.41 " +
            "h-3.84c-0.24,0-0.43,0.17-0.47,0.41L9.25,5.35C8.66,5.59,8.12,5.92,7.63,6.29L5.24,5.33c-0.22-0.08-0.47,0-0.59,0.22L2.74,8.87 " +
            "C2.62,9.08,2.66,9.34,2.86,9.48l2.03,1.58C4.84,11.36,4.8,11.69,4.8,12s0.02,0.64,0.07,0.94l-2.03,1.58 " +
            "c-0.18,0.14-0.23,0.41-0.12,0.61l1.92,3.32c0.12,0.22,0.37,0.29,0.59,0.22l2.39-0.96c0.5,0.38,1.03,0.7,1.62,0.94l0.36,2.54 " +
            "c0.05,0.24,0.24,0.41,0.48,0.41h3.84c0.24,0,0.44-0.17,0.47-0.41l0.36-2.54c0.59-0.24,1.13-0.56,1.62-0.94l2.39,0.96 " +
            "c0.22,0.08,0.47,0,0.59-0.22l1.92-3.32c0.12-0.22,0.07-0.47-0.12-0.61L19.14,12.94z M12,15.6c-1.98,0-3.6-1.62-3.6-3.6 " +
            "s1.62-3.6,3.6-3.6s3.6,1.62,3.6,3.6S13.98,15.6,12,15.6z",
    )

    /** Drawn for m2fp. A camera: a body with a raised top, and a ring for the lens (a hole with a disc in it). */
    val Camera = icon(
        "Camera",
        "M9,3 L15,3 L17,5 L20,5 C21.1,5,22,5.9,22,7 L22,19 C22,20.1,21.1,21,20,21 L4,21 C2.9,21,2,20.1,2,19 L2,7 " +
            "C2,5.9,2.9,5,4,5 L7,5 Z M12,8 A5,5,0,1,1,11.99,8 Z M12,10 A3,3,0,1,0,12.01,10 Z",
        PathFillType.EvenOdd,
    )

    // Black, which Icon tints.
    private fun icon(name: String, path: String, fillType: PathFillType = PathFillType.NonZero) =
        ImageVector.Builder("m2fp.$name", 24.dp, 24.dp, 24f, 24f)
            .addPath(addPathNodes(path), fillType, fill = SolidColor(Color.Black))
            .build()
}
