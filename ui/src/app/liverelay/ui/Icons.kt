package app.liverelay.ui

import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons with round ends, 24 × 24. Most outlines are from Feather (MIT License, Cole Bemis) and Lucide (ISC License, Lucide Contributors); only the ones in use. */
object Icons {
    private fun circle(x: Double, y: Double, r: Double) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"
    private fun line(name: String, vararg paths: String, width: Float = 1.8f, filled: Boolean = false) = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply { paths.forEach { addPath(addPathNodes(it), fill = if (filled) SolidColor(Color.Black) else null, stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) } }.build()
    }
    val Dashboard by line("home", "M3 10.2 12 3l9 7.2V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", "M9.5 21v-7h5v7")
    val Groups by line("users", "M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2", circle(9.0, 7.0, 4.0), "M23 21v-2a4 4 0 0 0-3-3.87", "M16 3.13a4 4 0 0 1 0 7.75")
    val Leaderboard by line("trophy", "M7 3h10v6.5a5 5 0 0 1-10 0z", "M7 5H4a1 1 0 0 0-1 1c0 2.6 1.6 4.6 4.2 5", "M17 5h3a1 1 0 0 1 1 1c0 2.6-1.6 4.6-4.2 5", "M12 14.5V18", "M8 21h8", "M9.5 21c0-1.7 1-3 2.5-3s2.5 1.3 2.5 3")
    val History by line("clock", circle(12.0, 12.0, 9.5), "M12 6.5V12l3.5 2")
    val ListAlt by line("list", "M9 6h12M9 12h12M9 18h12M3.5 6h.01M3.5 12h.01M3.5 18h.01", width = 2f)
    val ShowChart by line("chart", "M3 3v16a2 2 0 0 0 2 2h16", "m20 8-5.5 5.5-3.5-3.5-4 4")
    val MonitorHeart by line("activity", "M22 12h-4l-3 9L9 3l-3 9H2")
    val Science by line("flask", "M9.5 3v6.2L4.2 18.4A1.8 1.8 0 0 0 5.8 21h12.4a1.8 1.8 0 0 0 1.6-2.6L14.5 9.2V3", "M8 3h8", "M7 15h10")
    val Sync by line("sync", "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8", "M21 3v5h-5", "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16", "M8 16H3v5")
    val Settings by line("settings", circle(12.0, 12.0, 3.0), "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-2 2 2 2 0 0 1-2-2v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83 0 2 2 0 0 1 0-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1-2-2 2 2 0 0 1 2-2h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 0-2.83 2 2 0 0 1 2.83 0l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 2-2 2 2 0 0 1 2 2v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 0 2 2 0 0 1 0 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 2 2 2 2 0 0 1-2 2h-.09a1.65 1.65 0 0 0-1.51 1z")
    val SystemUpdate by line("update", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "M7.5 10.5 12 15l4.5-4.5", "M12 15V3")
    val Search by line("search", circle(11.0, 11.0, 7.5), "m21 21-4.6-4.6")
    val Highlight by line("megaphone", "m3 11 18-5v12L3 14v-3z", "M11.6 16.8a3 3 0 1 1-5.8-1.6")
    val Close by line("close", "M18 6 6 18M6 6l12 12")
    val MoreVert by line("more", "M12 5h.01M12 12h.01M12 19h.01", width = 3.2f)
    val ArrowBack by line("back", "M20 12H4", "m11 19-7-7 7-7")
    val PlayArrow by line("play", "M7.5 5.5v13l10.5-6.5z", width = 2f, filled = true)
    val Stop by line("stop", "M7 7h10v10H7z", width = 3.5f, filled = true)
    val Pause by line("pause", "M8.5 6v12M15.5 6v12", width = 3f)
    val FileDownload by line("download", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "M7.5 10.5 12 15l4.5-4.5", "M12 15V3")
    val FileUpload by line("upload", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "M16.5 7.5 12 3 7.5 7.5", "M12 3v12")
    val Delete by line("trash", "M3.5 6h17", "M18.5 6v13a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2V6", "M8.5 6V4.5a2 2 0 0 1 2-2h3a2 2 0 0 1 2 2V6", "M10 11v5.5M14 11v5.5")
    val Link by line("link", "M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71", "M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71")
    val Data by line("database", "M4 5.5c0-1.7 3.6-3 8-3s8 1.3 8 3-3.6 3-8 3-8-1.3-8-3z", "M4 5.5V12c0 1.7 3.6 3 8 3s8-1.3 8-3V5.5", "M4 12v6.5c0 1.7 3.6 3 8 3s8-1.3 8-3V12")
    val Warning by line("warning", "M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z", "M12 9v4.5", "M12 17h.01")
    val CheckCircle by line("check_circle", circle(12.0, 12.0, 9.5), "m8 12.3 2.8 2.8L16 9.5")
    val Check by line("check", "M20 6.5 9.5 17.5 4 12", width = 2.2f)
    val Error by line("error", circle(12.0, 12.0, 9.5), "M12 7.5v5", "M12 16.3h.01")
    val Info by line("info", circle(12.0, 12.0, 9.5), "M12 16.5v-5", "M12 7.7h.01")
    val Shield by line("shield", "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z", "m8.7 12 2.3 2.3 4.3-4.4")
    val VolumeUp by line("volume", "M11 5 6.5 9H3v6h3.5l4.5 4z", "M15.2 8.8a4.6 4.6 0 0 1 0 6.4", "M18.4 5.6a9 9 0 0 1 0 12.8")
    val QrCode by line("qr", "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3z", "M14 14h3v3M21 14v.01M14 21v-.01M18 21h3v-3")
    val CardGiftcard by line("gift", "M20 12v9H4v-9", "M2.5 7.5h19V12h-19z", "M12 21V7.5", "M12 7.5H7.7a2.4 2.4 0 0 1 0-4.8C10.9 2.7 12 7.5 12 7.5z", "M12 7.5h4.3a2.4 2.4 0 0 0 0-4.8C13.1 2.7 12 7.5 12 7.5z")
    val Favorite by line("heart", "M20.84 4.61a5.5 5.5 0 0 0-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 0 0-7.78 7.78L12 21.23l8.84-8.84a5.5 5.5 0 0 0 0-7.78z")
    val PersonAdd by line("person_add", "M16 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2", circle(8.5, 7.0, 4.0), "M20 8v6M23 11h-6")
    val Share by line("share", "m14.5 4.5 7 6.5-7 6.5v-4C9 13.5 5.5 15 2.5 19c.6-6 4.5-10 12-10.5z")
    val Star by line("star", "m12 2.5 2.95 5.98 6.6.96-4.78 4.65 1.13 6.57L12 17.56l-5.9 3.1 1.13-6.57L2.45 9.44l6.6-.96z")
    val StarFull by line("star_full", "m12 2.5 2.95 5.98 6.6.96-4.78 4.65 1.13 6.57L12 17.56l-5.9 3.1 1.13-6.57L2.45 9.44l6.6-.96z", filled = true)
    val Heart by line("heart", "M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7z")
    val Chat by line("chat", "M21 15a2 2 0 0 1-2 2H7.5L3 21V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z")
    val Visibility by line("eye", "M1.5 12S5.3 4.7 12 4.7 22.5 12 22.5 12 18.7 19.3 12 19.3 1.5 12 1.5 12z", circle(12.0, 12.0, 3.0))
    val ExpandMore by line("down", "m6 9.5 6 6 6-6")
    val ChevronRight by line("right", "m9.5 6 6 6-6 6")
    val ContentCopy by line("copy", "M20 9h-9a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h9a2 2 0 0 0 2-2v-9a2 2 0 0 0-2-2z", "M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1")
    val OpenWith by line("move", "M5 9l-3 3 3 3M9 5l3-3 3 3M15 19l-3 3-3-3M19 9l3 3-3 3M2 12h20M12 2v20")
    val Confetti by line("confetti", "M5.800 11.300 2 22l10.700-3.790", "M4 3h.010M22 8h.010M15 2h.010M22 20h.010", "m22 2-2.240.750a2.900 2.900 0 0 0-1.960 3.120c.100.860-.570 1.630-1.450 1.630h-.380c-.860 0-1.600.600-1.760 1.440L14 10", "m22 13-.820-.330c-.860-.340-1.820.200-1.980 1.110c-.110.700-.720 1.220-1.430 1.220H17", "m11 2 .330.820c.340.860-.200 1.820-1.110 1.980C9.520 4.900 9 5.520 9 6.230V7", "M11 13c1.930 1.930 2.830 4.170 2 5-.830.830-3.070-.070-5-2-1.930-1.930-2.830-4.170-2-5 .830-.830 3.070.070 5 2Z")
    val SportsEsports by line("gamepad", "M7 11.5h4M9 9.5v4", "M15.5 12.700h.01M17.8 10.300h.01", "M17.32 5H6.680a4 4 0 0 0-3.978 3.590C2.604 9.416 2 14.456 2 16a3 3 0 0 0 3 3c1 0 1.5-.5 2-1l1.414-1.414A2 2 0 0 1 9.828 16h4.344a2 2 0 0 1 1.414.586L17 18c.5.5 1 1 2 1a3 3 0 0 0 3-3c0-1.545-.604-6.584-.702-7.410A4 4 0 0 0 17.32 5z")
    val Add by line("add", "M12 5v14M5 12h14", width = 2.2f)
    val Coin by line("coin", circle(12.0, 12.0, 9.5), "m12 7.5 4.5 4.5-4.5 4.5L7.5 12z")
    val Moon by line("moon", "M21 12.800A9 9 0 1 1 11.2 3 7 7 0 0 0 21 12.800z")

    /** The mark of LiveRelay, one brush stroke in the shape of an R. Drawn with its own colours. The same path is in tools/make-icon.cjs and in the icons of the phone app. */
    const val MARK = "M16 77C26 77 31 68 33.5 56C36 43 37 16.5 59 16.5C70 16.5 76 22 76 31C76 44 60 53 40 53.5M41 54.5C47 64 56 78 83 77"
    val Mark by lazy(LazyThreadSafetyMode.NONE) { ImageVector.Builder("mark", 40.dp, 40.dp, 100f, 100f).apply { addPath(addPathNodes(MARK), stroke = Brush.linearGradient(listOf(Color(0xFF4B93FF), Color(0xFF1459FA), Color(0xFF0533C8)), androidx.compose.ui.geometry.Offset(20f, 10f), androidx.compose.ui.geometry.Offset(82f, 86f)), strokeLineWidth = 15f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) }.build() }
}
