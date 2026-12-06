package app.xingchen.toolbox.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.Surface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.util.Locale
import kotlin.math.asin
import kotlin.math.sqrt

@Composable
internal fun LevelContent() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val display = LocalView.current.display
    val manager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val sensor = remember { manager.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) }
    var x by remember { mutableFloatStateOf(0f) }
    var y by remember { mutableFloatStateOf(0f) }
    var zeroX by remember { mutableFloatStateOf(0f) }
    var zeroY by remember { mutableFloatStateOf(0f) }
    var available by remember { mutableStateOf(sensor != null) }
    var received by remember { mutableStateOf(false) }
    DisposableEffect(sensor, lifecycle, display) {
        var last = 0L
        val gravity = FloatArray(3)
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size < 3) return
                for (i in 0..2) gravity[i] = if (!received || sensor?.type == Sensor.TYPE_GRAVITY) event.values[i] else 0.85f * gravity[i] + 0.15f * event.values[i]
                if (event.timestamp - last < 50_000_000) return
                last = event.timestamp
                val norm = sqrt(gravity.sumOf { (it * it).toDouble() }).toFloat()
                if (norm < 1f || !norm.isFinite()) return
                val rawX = gravity[0] / norm
                val rawY = gravity[1] / norm
                val axes = when (display?.rotation) {
                    Surface.ROTATION_90 -> rawY to -rawX
                    Surface.ROTATION_180 -> -rawX to -rawY
                    Surface.ROTATION_270 -> -rawY to rawX
                    else -> rawX to rawY
                }
                x = Math.toDegrees(asin(axes.first.coerceIn(-1f, 1f)).toDouble()).toFloat()
                y = Math.toDegrees(asin(axes.second.coerceIn(-1f, 1f)).toDouble()).toFloat()
                received = true
            }
        }
        fun register() {
            available = sensor != null && manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) register()
            if (event == Lifecycle.Event.ON_PAUSE) manager.unregisterListener(listener)
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) register()
        onDispose { manager.unregisterListener(listener); lifecycle.removeObserver(observer) }
    }
    val dx = x - zeroX
    val dy = y - zeroY
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            ToolHero("放平手机，一眼看懂倾斜", "气泡居中时接近水平，横向与纵向倾角实时更新。", Icons.Outlined.ScreenRotation, "本机传感器 · 无需联网")
            Spacer(Modifier.height(12.dp))
            if (!available) Text("此设备没有可用的重力或加速度传感器", color = MaterialTheme.colorScheme.error)
            else if (!received) Text("正在等待传感器数据…")
        }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Canvas(Modifier.fillMaxWidth().aspectRatio(1f).padding(24.dp)) {
                    val r = size.minDimension / 2f - 8.dp.toPx()
                    drawCircle(outline.copy(alpha = 0.4f), r, style = Stroke(1.dp.toPx()))
                    drawCircle(outline.copy(alpha = 0.3f), r * 0.45f, style = Stroke(1.dp.toPx()))
                    drawLine(outline.copy(alpha = 0.4f), Offset(center.x - r, center.y), Offset(center.x + r, center.y))
                    drawLine(outline.copy(alpha = 0.4f), Offset(center.x, center.y - r), Offset(center.x, center.y + r))
                    val position = Offset(center.x + (dx / 30f).coerceIn(-1f, 1f) * r * 0.75f, center.y - (dy / 30f).coerceIn(-1f, 1f) * r * 0.75f)
                    drawCircle(primary.copy(alpha = 0.25f), r * 0.19f, position)
                    drawCircle(primary, r * 0.12f, position)
                }
            }
        }
        item {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("横向 ${String.format(Locale.ROOT, "%.1f°", dx)}", style = MaterialTheme.typography.titleLarge)
                Text("纵向 ${String.format(Locale.ROOT, "%.1f°", dy)}", style = MaterialTheme.typography.titleLarge)
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(enabled = available && received, onClick = { zeroX = x; zeroY = y }) { Text("以当前平面校零") }
                OutlinedButton(onClick = { zeroX = 0f; zeroY = 0f }) { Text("重置校准") }
            }
            Text("请静止测量，移动会影响读数。结果取决于手机传感器与机身平整度，适用于日常参考。离开页面或切到后台时停止采样。", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun DeviceInfoContent() {
    val context = LocalContext.current
    val view = LocalView.current
    var refresh by remember { mutableIntStateOf(0) }
    val sections = remember(refresh, view.width, view.height) {
        val activity = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
        val storage = StatFs(Environment.getDataDirectory().absolutePath)
        val sensors = (context.getSystemService(Context.SENSOR_SERVICE) as SensorManager).getSensorList(Sensor.TYPE_ALL)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val charging = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        fun gb(bytes: Long) = String.format(Locale.ROOT, "%.2f GiB", bytes / 1073741824.0)
        listOf(
            "设备与系统" to listOf("品牌 / 型号" to "${Build.BRAND} ${Build.MODEL}", "制造商" to Build.MANUFACTURER,
                "Android" to "${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}", "安全补丁" to Build.VERSION.SECURITY_PATCH,
                "支持架构" to Build.SUPPORTED_ABIS.joinToString()),
            "当前显示区域" to listOf("应用区域" to "${view.width} × ${view.height} px", "密度" to "${context.resources.displayMetrics.densityDpi} dpi",
                "屏幕刷新率" to "${view.display?.refreshRate ?: 0} Hz"),
            "内存与存储" to listOf("物理内存" to gb(memory.totalMem), "当前可用内存" to gb(memory.availMem),
                "数据分区总量" to gb(storage.totalBytes), "数据分区可用" to gb(storage.availableBytes)),
            "电池" to listOf("电量" to if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "不可用",
                "外部供电" to if (charging) "已连接" else "未连接", "温度" to if (temp != Int.MIN_VALUE) "${temp / 10f} °C" else "不可用"),
            "可用传感器（${sensors.size}）" to sensors.map { it.name to "${it.vendor} · type ${it.type}" }
        )
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            ToolHero("了解手机的当前状态", "设备、屏幕、存储和电池集中查看，只读取系统公开信息。", Icons.Outlined.PhoneAndroid, "本机检测 · 无需特殊权限")
            TextButton(onClick = { refresh++ }) { Text("刷新读数") }
        }
        sections.forEach { (title, values) -> item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    values.forEach { (key, value) ->
                        Text(key, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } }
    }
}
