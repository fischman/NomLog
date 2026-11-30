package org.fischman.m2fp.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's icons, 24 × 24, as SVG path data. All but the camera are Material icons (Icons.Filled.*), with the paths
 * that androidx.compose.material:material-icons-core 1.7.8 draws them with: the app needs only these few of its
 * icons.
 */
object AppIcons {
    val AddCircle = icon(
        "AddCircle",
        "M12,2 C6.48,2,2,6.48,2,12 s4.48,10,10,10 s10,-4.48,10,-10 S17.52,2,12,2 Z M17,13 h-4 v4 h-2 v-4 L7,13 v-2 h4 L11,7 h2 v4 h4 v2 Z",
    )
    val ArrowDropDown = icon("ArrowDropDown", "M7,10 l5,5 l5,-5 Z")
    val DateRange = icon(
        "DateRange",
        "M9,11 L7,11 v2 h2 v-2 Z M13,11 h-2 v2 h2 v-2 Z M17,11 h-2 v2 h2 v-2 Z M19,4 h-1 L18,2 h-2 v2 L8,4 L8,2 L6,2 v2 L5,4 " +
            "c-1.11,0,-1.99,0.9,-1.99,2 L3,20 c0,1.1,0.89,2,2,2 h14 c1.1,0,2,-0.9,2,-2 L21,6 c0,-1.1,-0.9,-2,-2,-2 Z " +
            "M19,20 L5,20 L5,9 h14 v11 Z",
    )
    val Settings = icon(
        "Settings",
        "M19.14,12.94 c0.04,-0.3,0.06,-0.61,0.06,-0.94 c0,-0.32,-0.02,-0.64,-0.07,-0.94 l2.03,-1.58 " +
            "c0.18,-0.14,0.23,-0.41,0.12,-0.61 l-1.92,-3.32 c-0.12,-0.22,-0.37,-0.29,-0.59,-0.22 l-2.39,0.96 " +
            "c-0.5,-0.38,-1.03,-0.7,-1.62,-0.94 L14.4,2.81 c-0.04,-0.24,-0.24,-0.41,-0.48,-0.41 h-3.84 " +
            "c-0.24,0,-0.43,0.17,-0.47,0.41 L9.25,5.35 C8.66,5.59,8.12,5.92,7.63,6.29 L5.24,5.33 " +
            "c-0.22,-0.08,-0.47,0,-0.59,0.22 L2.74,8.87 C2.62,9.08,2.66,9.34,2.86,9.48 l2.03,1.58 " +
            "C4.84,11.36,4.8,11.69,4.8,12 s0.02,0.64,0.07,0.94 l-2.03,1.58 c-0.18,0.14,-0.23,0.41,-0.12,0.61 " +
            "l1.92,3.32 c0.12,0.22,0.37,0.29,0.59,0.22 l2.39,-0.96 c0.5,0.38,1.03,0.7,1.62,0.94 l0.36,2.54 " +
            "c0.05,0.24,0.24,0.41,0.48,0.41 h3.84 c0.24,0,0.44,-0.17,0.47,-0.41 l0.36,-2.54 " +
            "c0.59,-0.24,1.13,-0.56,1.62,-0.94 l2.39,0.96 c0.22,0.08,0.47,0,0.59,-0.22 l1.92,-3.32 " +
            "c0.12,-0.22,0.07,-0.47,-0.12,-0.61 L19.14,12.94 Z M12,15.6 c-1.98,0,-3.6,-1.62,-3.6,-3.6 " +
            "s1.62,-3.6,3.6,-3.6 s3.6,1.62,3.6,3.6 S13.98,15.6,12,15.6 Z",
    )

    /** A camera: a body with a raised top, and a ring for the lens (a hole with a disc in it). */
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
