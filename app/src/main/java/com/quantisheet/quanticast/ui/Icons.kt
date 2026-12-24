package com.quantisheet.quanticast.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * QuantiClip's own line icons: one set, drawn on a 24 grid with a 1.75 stroke and round ends.
 * No emoji and no stock icons anywhere in the app.
 */
object Glyph {
    private fun icon(name: String, stroke: String, fill: String = "", width: Float = 1.75f) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        if (stroke.isNotEmpty()) addPath(addPathNodes(stroke), stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        if (fill.isNotEmpty()) addPath(addPathNodes(fill), fill = SolidColor(Color.Black))
    }.build()

    private const val RING = "M12 3.75a8.25 8.25 0 1 0 0 16.5a8.25 8.25 0 1 0 0-16.5z"

    val Record = icon("record", RING, "M12 7.25a4.75 4.75 0 1 0 0 9.5a4.75 4.75 0 1 0 0-9.5z")
    val Snap = icon("snap", "M4 8.5v-2A2.5 2.5 0 0 1 6.5 4h2M15.5 4h2A2.5 2.5 0 0 1 20 6.5v2M20 15.5v2a2.5 2.5 0 0 1-2.5 2.5h-2M8.5 20h-2A2.5 2.5 0 0 1 4 17.5v-2M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z")
    val Guide = icon("guide", "M10 7h10M10 12h10M10 17h10", "M5.5 5.75a1.25 1.25 0 1 0 0 2.5a1.25 1.25 0 1 0 0-2.5zM5.5 10.75a1.25 1.25 0 1 0 0 2.5a1.25 1.25 0 1 0 0-2.5zM5.5 15.75a1.25 1.25 0 1 0 0 2.5a1.25 1.25 0 1 0 0-2.5z")
    val Mic = icon("mic", "M12 3.5a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0v-5a3 3 0 0 0-3-3zM6.5 11a5.5 5.5 0 0 0 11 0M12 16.5v4M9 20.5h6")
    val MicOff = icon("mic off", "M15 10V6.5a3 3 0 0 0-5.6-1.5M9 9v2.5a3 3 0 0 0 4.9 2.3M6.5 11a5.5 5.5 0 0 0 9 4.2M17.5 11c0 .6-.1 1.2-.3 1.7M12 16.5v4M9 20.5h6M4 4l16 16")
    val Film = icon("recording", "M3.5 7a2.5 2.5 0 0 1 2.5-2.5h12A2.5 2.5 0 0 1 20.5 7v10a2.5 2.5 0 0 1-2.5 2.5H6A2.5 2.5 0 0 1 3.5 17z", "M10 8.8v6.4a.5.5 0 0 0 .76.43l5.1-3.2a.5.5 0 0 0 0-.86l-5.1-3.2A.5.5 0 0 0 10 8.8z")
    val Play = icon("play", "", "M8 5.6v12.8a1 1 0 0 0 1.5.86l10.4-6.4a1 1 0 0 0 0-1.72L9.5 4.74A1 1 0 0 0 8 5.6z")
    val Pause = icon("pause", "M8.5 5.5v13M15.5 5.5v13", width = 2.5f)
    val Share = icon("share", "M12 3.5v11M8 7.5l4-4 4 4M7 10.5H6.5a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2v-6a2 2 0 0 0-2-2H17")
    val Save = icon("save", "M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19.5h14")
    val Trash = icon("trash", "M4.5 7h15M9.5 7V5a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1v2M6.5 7l.8 11.6a2 2 0 0 0 2 1.9h5.4a2 2 0 0 0 2-1.9L17.5 7M10.5 11v5.5M13.5 11v5.5")
    val More = icon("more", "", "M6 10.6a1.4 1.4 0 1 0 0 2.8a1.4 1.4 0 1 0 0-2.8zM12 10.6a1.4 1.4 0 1 0 0 2.8a1.4 1.4 0 1 0 0-2.8zM18 10.6a1.4 1.4 0 1 0 0 2.8a1.4 1.4 0 1 0 0-2.8z")
    val Undo = icon("undo", "M9 6L5 10l4 4M5 10h9.5a4.75 4.75 0 0 1 0 9.5H11")
    val Redo = icon("redo", "M15 6l4 4-4 4M19 10H9.5a4.75 4.75 0 0 0 0 9.5H13")
    val Close = icon("close", "M6.5 6.5l11 11M17.5 6.5l-11 11")
    val Check = icon("check", "M5 12.5l4.5 4.5L19 7.5")
    val Select = icon("select", "M6 4.5l12 7-5.2 1.6-2.6 5.4z")
    val Arrow = icon("arrow", "M6 18L18 6M10 6h8v8")
    val Box = icon("box", "M4.5 6.5a2 2 0 0 1 2-2h11a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-11a2 2 0 0 1-2-2z")
    val Highlight = icon("highlight", "M14.5 4.5l5 5-8.5 8.5H6v-5zM12 7l5 5M4 20.5h16")
    val Text = icon("text", "M5.5 7V5h13v2M12 5v14M9.5 19h5")
    val Number = icon("number", RING + "M10.6 9.4L12.6 8v8")
    val Blur = icon("blur", "", "M4.5 4.5h4.2v4.2H4.5zM15.3 4.5h4.2v4.2h-4.2zM9.9 9.9h4.2v4.2H9.9zM4.5 15.3h4.2v4.2H4.5zM15.3 15.3h4.2v4.2h-4.2z")
    val Crop = icon("crop", "M7 3.5V17h13.5M3.5 7H17v13.5")
    val Plus = icon("plus", "M12 5.5v13M5.5 12h13")
    val Up = icon("up", "M6.5 14.5L12 9l5.5 5.5")
    val Down = icon("down", "M6.5 9.5L12 15l5.5-5.5")
    val Pencil = icon("pencil", "M15.5 4.5l4 4L9 19H5v-4zM13 7l4 4")
    val Info = icon("info", "$RING M12 11v5", "M12 7a1.1 1.1 0 1 0 0 2.2a1.1 1.1 0 1 0 0-2.2z")
    val Photo = icon("photo", "M4 6.5a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM4 16l4.5-4.5 4 4 2.5-2.5 5 5", "M15.5 7.5a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z")
    val Paste = icon("paste", "M9 3.5h6v3H9zM8 5H6.5A1.5 1.5 0 0 0 5 6.5v12A1.5 1.5 0 0 0 6.5 20h11a1.5 1.5 0 0 0 1.5-1.5v-12A1.5 1.5 0 0 0 17.5 5H16")
    val Doc = icon("document", "M7 3.5h7l4.5 4.5v11.5a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1v-15a1 1 0 0 1 1-1zM14 3.5V8h4.5M9 13h6M9 16.5h4")
    val Stop = icon("stop", "", "M7.5 6h9A1.5 1.5 0 0 1 18 7.5v9a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 6 16.5v-9A1.5 1.5 0 0 1 7.5 6z")
    val Tile = icon("quick settings", "M4 5.5A1.5 1.5 0 0 1 5.5 4h4A1.5 1.5 0 0 1 11 5.5v4A1.5 1.5 0 0 1 9.5 11h-4A1.5 1.5 0 0 1 4 9.5zM13 5.5A1.5 1.5 0 0 1 14.5 4h4A1.5 1.5 0 0 1 20 5.5v4a1.5 1.5 0 0 1-1.5 1.5h-4A1.5 1.5 0 0 1 13 9.5zM4 14.5A1.5 1.5 0 0 1 5.5 13h4a1.5 1.5 0 0 1 1.5 1.5v4A1.5 1.5 0 0 1 9.5 20h-4A1.5 1.5 0 0 1 4 18.5z", "M16.5 13.25a3.25 3.25 0 1 0 0 6.5a3.25 3.25 0 1 0 0-6.5z")
    val Cloud = icon("cloud", "M7 18.5a4 4 0 0 1-.6-7.95A5.75 5.75 0 0 1 17.5 9.8a4.4 4.4 0 0 1-.5 8.7z")
    val CloudUp = icon("upload", "M8 18.5H7a4 4 0 0 1-.6-7.95A5.75 5.75 0 0 1 17.5 9.8a4.4 4.4 0 0 1-.5 8.7h-1M12 20v-7.5M9.25 15L12 12.25 14.75 15")
    val CloudDone = icon("uploaded", "M7 18.5a4 4 0 0 1-.6-7.95A5.75 5.75 0 0 1 17.5 9.8a4.4 4.4 0 0 1-.5 8.7zM9.25 13.75l2 2 3.75-3.75")
    val Crate = icon("crate", "M12 3.75l7.25 4v8.5l-7.25 4-7.25-4v-8.5zM4.75 7.75L12 11.75l7.25-4M12 11.75v8.5")
    val Shared = icon("shared", "M12.5 18.25H6A2.25 2.25 0 0 1 3.75 16V8A2.25 2.25 0 0 1 6 5.75h3.2l2 2.25H18A2.25 2.25 0 0 1 20.25 10.25v1.5M15.5 17.5h5.25M18.25 15l2.5 2.5-2.5 2.5")
    val Link = icon("link", "M10 14a4 4 0 0 0 5.7 0l3.1-3.1a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3.1 3.1a4 4 0 0 0 5.7 5.7l1-1")
    val Folder = icon("folder", "M3.75 8A2.25 2.25 0 0 1 6 5.75h3.2l2 2.25H18A2.25 2.25 0 0 1 20.25 10.25V16A2.25 2.25 0 0 1 18 18.25H6A2.25 2.25 0 0 1 3.75 16z")
    val Wifi = icon("wifi", "M4 9.8a11.5 11.5 0 0 1 16 0M6.8 12.9a7.5 7.5 0 0 1 10.4 0M9.6 16a3.5 3.5 0 0 1 4.8 0M12 18.9v.01")
    val Next = icon("next", "M9.5 6l6 6-6 6")
    val Tv = icon("tv", "M3.75 7.5A2.25 2.25 0 0 1 6 5.25h12a2.25 2.25 0 0 1 2.25 2.25v7A2.25 2.25 0 0 1 18 16.75H6a2.25 2.25 0 0 1-2.25-2.25zM8.5 19.75h7")
    val Phone = icon("phone", "M7 5.5A2.25 2.25 0 0 1 9.25 3.25h5.5A2.25 2.25 0 0 1 17 5.5v13a2.25 2.25 0 0 1-2.25 2.25h-5.5A2.25 2.25 0 0 1 7 18.5zM10.75 17.75h2.5")
    val Copy = icon("copy", "M10.5 8.5h6.75a2 2 0 0 1 2 2v6.75a2 2 0 0 1-2 2H10.5a2 2 0 0 1-2-2V10.5a2 2 0 0 1 2-2zM5.75 15.25a1.5 1.5 0 0 1-1-1.4V6.5a2 2 0 0 1 2-2h7.1a1.5 1.5 0 0 1 1.4 1")
    val Sound = icon("sound", "M4 9.5v5h3.5L12 18.5v-13L7.5 9.5zM15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11")
}
