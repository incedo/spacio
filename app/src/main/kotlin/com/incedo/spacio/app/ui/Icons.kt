package com.incedo.spacio.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.incedo.spacio.core.CleanGroup

/** Eenvoudige lijniconen in een vlak van 24 bij 24. */
object Icons {
    private fun line(path: String) = ImageVector.Builder(
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )
        .addPath(
            addPathNodes(path),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()

    private val sparkles = line("M10 4 L12 10 L18 12 L12 14 L10 20 L8 14 L2 12 L8 10 Z M19 3 V7 M17 5 H21")
    private val box = line("M4 8 L12 4 L20 8 V16 L12 20 L4 16 Z M4 8 L12 12 L20 8 M12 12 V20")
    private val phone = line(
        "M8 3 H16 A1.5 1.5 0 0 1 17.5 4.5 V19.5 A1.5 1.5 0 0 1 16 21 H8 A1.5 1.5 0 0 1 6.5 19.5 V4.5 A1.5 1.5 0 0 1 8 3 Z M11 18 H13",
    )
    private val code = line("M8 7 L3 12 L8 17 M16 7 L21 12 L16 17 M13.5 5 L10.5 19")
    private val layers = line("M12 4 L21 9 L12 14 L3 9 Z M3 14 L12 19 L21 14")
    private val window = line("M4 5 H20 V19 H4 Z M4 9 H20")
    private val download = line("M12 4 V15 M7 10.5 L12 15.5 L17 10.5 M4 20 H20")
    private val branch = line(
        "M7 7 V17 M7 7 A2 2 0 1 0 6.99 7 M7 21 A2 2 0 1 0 6.99 21 M17 9 A2 2 0 1 0 16.99 9 M17 9 C17 13 7 12 7 17",
    )
    private val clock = line("M12 4 A8 8 0 1 1 11.99 4 Z M12 8 V12 L15 14")
    private val archive = line("M3 5 H21 V9 H3 Z M5 9 V19 H19 V9 M10 13 H14")

    val screens: Map<Screen, ImageVector> = mapOf(
        Screen.Overview to line("M4 11 L12 4 L20 11 V20 H14 V14 H10 V20 H4 Z"),
        Screen.Space to line("M4 4 H13 V20 H4 Z M13 4 H20 V11 H13 M20 11 V20 H13"),
        Screen.History to clock,
        Screen.Apps to line("M4 4 H10 V10 H4 Z M14 4 H20 V10 H14 Z M4 14 H10 V20 H4 Z M14 14 H20 V20 H14 Z"),
        Screen.Cleanup to sparkles,
        Screen.Goal to line("M4 8 H20 M4 16 H20 M9 5.5 V10.5 M15 13.5 V18.5"),
        Screen.Advice to line("M4 5 H20 V16 H12 L7 20 V16 H4 Z M8 9 H16 M8 12 H13"),
        Screen.Duplicates to line("M8 8 H20 V20 H8 Z M16 8 V4 H4 V16 H8"),
        Screen.Proposal to line("M3 6 H11 V18 H3 Z M14 12 H21 M18 8.5 L21.5 12 L18 15.5"),
        Screen.Archive to archive,
        Screen.Restore to line("M4 9 H14 A5.5 5.5 0 0 1 14 20 H8 M8 5 L4 9 L8 13"),
        Screen.Settings to line(
            "M10.3 5.6 L10.5 3.1 L13.5 3.1 L13.7 5.6 L15.3 6.3 L17.2 4.7 L19.3 6.8 L17.7 8.7 L18.4 10.3 L20.9 10.5 L20.9 13.5 L18.4 13.7 L17.7 15.3 L19.3 17.2 L17.2 19.3 L15.3 17.7 L13.7 18.4 L13.5 20.9 L10.5 20.9 L10.3 18.4 L8.7 17.7 L6.8 19.3 L4.7 17.2 L6.3 15.3 L5.6 13.7 L3.1 13.5 L3.1 10.5 L5.6 10.3 L6.3 8.7 L4.7 6.8 L6.8 4.7 L8.7 6.3 Z M12 9 A3 3 0 1 1 11.99 9 Z",
        ),
    )

    fun of(group: CleanGroup): ImageVector = when (group) {
        CleanGroup.Projects -> code
        CleanGroup.Worktrees -> branch
        CleanGroup.QuietProjects -> archive
        CleanGroup.AiModels -> sparkles
        CleanGroup.Packages -> box
        CleanGroup.AppBuilding -> phone
        CleanGroup.Containers -> layers
        CleanGroup.Editors -> window
        CleanGroup.Installers -> download
        CleanGroup.Caches -> clock
    }
}
