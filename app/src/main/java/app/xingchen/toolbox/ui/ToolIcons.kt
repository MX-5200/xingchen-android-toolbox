package app.xingchen.toolbox.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.NoteAlt
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SportsScore
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CurrencyYuan
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Percent
import androidx.compose.material.icons.outlined.Scale
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.TextFormat
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.ui.graphics.vector.ImageVector
import app.xingchen.toolbox.tools.ToolCategory

fun toolIcon(id: String, category: ToolCategory): ImageVector = when (id) {
    "video_parse" -> Icons.Outlined.VideoLibrary
    "video_search" -> Icons.Outlined.Movie
    "online_novel" -> Icons.Outlined.MenuBook
    "online_music" -> Icons.Outlined.LibraryMusic
    "temp_mail" -> Icons.Outlined.MarkEmailUnread
    "qr_code" -> Icons.Outlined.QrCode2
    "file_hash" -> Icons.Outlined.FactCheck
    "archive_zip" -> Icons.Outlined.Storage
    "focus_timer" -> Icons.Outlined.Timer
    "local_media" -> Icons.Outlined.VideoLibrary
    "image_ocr" -> Icons.Outlined.PhotoCamera
    "image_edit" -> Icons.Outlined.Edit
    "batch_rename" -> Icons.Outlined.FormatListNumbered
    "audio_extract" -> Icons.Outlined.AudioFile
    "image_compress", "batch_image" -> Icons.Outlined.Compress
    "text_compare" -> Icons.Outlined.CompareArrows
    "notes" -> Icons.Outlined.NoteAlt
    "todo" -> Icons.Outlined.Checklist
    "draw_lots" -> Icons.Outlined.Shuffle
    "habit_tracker" -> Icons.Outlined.EventAvailable
    "timetable" -> Icons.Outlined.CalendarMonth
    "ledger" -> Icons.Outlined.CurrencyYuan
    "pdf_images", "pdf_viewer", "pdf_organize" -> Icons.Outlined.PictureAsPdf
    "stopwatch" -> Icons.Outlined.Timer
    "scoreboard" -> Icons.Outlined.SportsScore
    "spirit_level" -> Icons.Outlined.ScreenRotation
    "storage_manager" -> Icons.Outlined.Storage
    "markdown_editor" -> Icons.Outlined.Description
    "pdf_text" -> Icons.Outlined.PictureAsPdf
    "image_metadata" -> Icons.Outlined.PrivacyTip
    "compass" -> Icons.Outlined.Explore
    "screen_ruler" -> Icons.Outlined.Straighten
    "device_info" -> Icons.Outlined.PhoneAndroid
    "calculator" -> Icons.Outlined.Calculate
    "percentage" -> Icons.Outlined.Percent
    "discount" -> Icons.Outlined.LocalOffer
    "rmb" -> Icons.Outlined.CurrencyYuan
    "length" -> Icons.Outlined.Straighten
    "mass" -> Icons.Outlined.Scale
    "temperature" -> Icons.Outlined.Thermostat
    "area" -> Icons.Outlined.SquareFoot
    "speed" -> Icons.Outlined.Speed
    "duration" -> Icons.Outlined.Timer
    "text_stats" -> Icons.Outlined.TextFields
    "dedup", "sort" -> Icons.AutoMirrored.Outlined.ViewList
    "replace", "case" -> Icons.Outlined.TextFormat
    "base64", "unicode" -> Icons.Outlined.Code
    "url" -> Icons.Outlined.Language
    "json" -> Icons.Outlined.DataObject
    "hash" -> Icons.Outlined.Fingerprint
    "uuid" -> Icons.Outlined.Key
    "password" -> Icons.Outlined.Password
    "radix" -> Icons.Outlined.Numbers
    "color" -> Icons.Outlined.Palette
    "timestamp", "date_diff" -> Icons.Outlined.Schedule
    "random", "decision" -> Icons.Outlined.Shuffle
    "bmi" -> Icons.Outlined.FitnessCenter
    "loan" -> Icons.Outlined.AccountBalance
    "compound" -> Icons.Outlined.TrendingUp
    "statistics" -> Icons.Outlined.Analytics
    "gcd_lcm", "fraction" -> Icons.Outlined.Functions
    "volume" -> Icons.Outlined.WaterDrop
    "storage" -> Icons.Outlined.Storage
    "pressure" -> Icons.Outlined.Compress
    "energy", "power" -> Icons.Outlined.Bolt
    "angle" -> Icons.Outlined.RotateRight
    "text_clean" -> Icons.Outlined.CleaningServices
    "line_number" -> Icons.Outlined.FormatListNumbered
    "html", "utf8_hex" -> Icons.Outlined.Code
    "url_parse", "timezone" -> Icons.Outlined.Public
    "date_add", "workdays" -> Icons.Outlined.CalendarMonth
    else -> when (category) {
        ToolCategory.IMAGE -> Icons.Outlined.Image
        ToolCategory.OFFICE -> Icons.Outlined.NoteAlt
        ToolCategory.MEDIA -> Icons.Outlined.VideoLibrary
        ToolCategory.READING -> Icons.Outlined.MenuBook
        ToolCategory.NETWORK -> Icons.Outlined.Public
        ToolCategory.DEVICE -> Icons.Outlined.PhoneAndroid
        ToolCategory.CALCULATE -> Icons.Outlined.Functions
        ToolCategory.CONVERT -> Icons.Outlined.SwapHoriz
        ToolCategory.TEXT -> Icons.Outlined.TextFields
        ToolCategory.DEVELOP -> Icons.Outlined.Code
        ToolCategory.TIME -> Icons.Outlined.Schedule
    }
}
