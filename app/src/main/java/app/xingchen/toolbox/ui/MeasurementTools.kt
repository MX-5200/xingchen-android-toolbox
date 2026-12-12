package app.xingchen.toolbox.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.xingchen.toolbox.features.MeasurementLogic
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun CompassContent() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val display = LocalView.current.display
    val manager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    // A geomagnetic vector points to magnetic north. Do not label a game rotation vector as north.
    val sensor = remember { manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        ?: manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) }
    var heading by remember { mutableFloatStateOf(0f) }
    var received by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(sensor != null) }
    var accuracy by remember { mutableIntStateOf(0) }
    var locked by rememberSaveable { mutableStateOf<Float?>(null) }
    DisposableEffect(sensor, lifecycle, display) {
        val matrix = FloatArray(9)
        val remapped = FloatArray(9)
        val angles = FloatArray(3)
        var last = 0L
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, value: Int) { accuracy = value }
            override fun onSensorChanged(event: SensorEvent) {
                if (event.timestamp - last < 60_000_000L) return
                last = event.timestamp
                accuracy = event.accuracy
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                val axes = when (display?.rotation) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                if (!SensorManager.remapCoordinateSystem(matrix, axes.first, axes.second, remapped)) return
                SensorManager.getOrientation(remapped, angles)
                heading = MeasurementLogic.normalizedDegrees(Math.toDegrees(angles[0].toDouble()).toFloat())
                received = true
            }
        }
        fun register() { active = sensor != null && manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) register()
            if (event == Lifecycle.Event.ON_PAUSE) manager.unregisterListener(listener)
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) register()
        onDispose { lifecycle.removeObserver(observer); manager.unregisterListener(listener) }
    }
    val value = locked ?: heading
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ToolHero("找到你的方向", "使用地磁旋转传感器显示手机顶部的磁北方位；锁定可保留当前读数。不读取定位，不计算真北，远离磁铁和金属。", Icons.Outlined.Explore, "磁北 · 无定位权限") }
        if (!active) item { ToolNotice("当前设备没有可用的地磁旋转矢量传感器，无法提供可靠指南针。", true) }
        else if (!received) item { Text("正在等待地磁数据…") }
        else {
            item { GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(String.format(Locale.ROOT, "%.0f° · %s", value, MeasurementLogic.direction(value)), style = MaterialTheme.typography.headlineMedium)
                    Canvas(Modifier.fillMaxWidth().aspectRatio(1f).padding(14.dp)) {
                        val radius = size.minDimension * .46f
                        drawCircle(outline.copy(alpha = .5f), radius, style = Stroke(2.dp.toPx()))
                        for (i in 0..35) {
                            val angle = Math.toRadians((i * 10 - 90).toDouble())
                            val inner = radius * if (i % 9 == 0) .84f else .92f
                            drawLine(outline, Offset(center.x + cos(angle).toFloat() * inner, center.y + sin(angle).toFloat() * inner),
                                Offset(center.x + cos(angle).toFloat() * radius, center.y + sin(angle).toFloat() * radius), 1.dp.toPx())
                        }
                        // Needle points toward magnetic north relative to the top of the phone.
                        val angle = Math.toRadians((-value - 90).toDouble())
                        val tip = Offset(center.x + cos(angle).toFloat() * radius * .75f, center.y + sin(angle).toFloat() * radius * .75f)
                        val tail = Offset(center.x - cos(angle).toFloat() * radius * .5f, center.y - sin(angle).toFloat() * radius * .5f)
                        drawLine(outline.copy(alpha = .6f), center, tail, 7.dp.toPx())
                        drawLine(primary, center, tip, 7.dp.toPx())
                        drawCircle(primary, 8.dp.toPx())
                    }
                    Button(onClick = { locked = if (locked == null) heading else null }) { Text(if (locked == null) "锁定方位" else "继续实时测量") }
                }
            } }
            item { ToolNotice(if (accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW) "地磁精度较低，请远离磁性物体，缓慢做 8 字转动校准后再测量。" else "精度状态正常。请保持手机平稳；磁北与地图真北可能不同。") }
        }
    }
}

@Composable
internal fun ScreenRulerContent() {
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("screen-ruler", Context.MODE_PRIVATE) }
    var factor by rememberSaveable { mutableFloatStateOf(preferences.getFloat("factor", 1f).coerceIn(.5f, 2f)) }
    var first by rememberSaveable { mutableFloatStateOf(.1f) }
    var second by rememberSaveable { mutableFloatStateOf(.8f) }
    var width by remember { mutableIntStateOf(0) }
    val density = context.resources.displayMetrics.xdpi.takeIf { it.isFinite() && it > 0 } ?: 160f
    val pixelsPerCm = density / 2.54f * factor
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { ToolHero("屏幕就是一把小尺", "系统报告的物理密度可能有误，先用实体尺核对 5 cm 校准线，再保存比例。双游标间距按厘米显示，仅供日常参考。", Icons.Outlined.Straighten, "实体校准 · 本机测量") }
        item { GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(String.format(Locale.ROOT, "游标间距 %.2f cm", MeasurementLogic.distanceCm(first * width, second * width, pixelsPerCm)), style = MaterialTheme.typography.headlineSmall)
                Canvas(Modifier.fillMaxWidth().height(150.dp).onSizeChanged { width = it.width }) {
                    drawLine(outline, Offset(0f, 20.dp.toPx()), Offset(size.width, 20.dp.toPx()), 2.dp.toPx())
                    val marks = (size.width / pixelsPerCm * 10).toInt().coerceIn(0, 500)
                    val labels = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = outline.toArgb(); textSize = 12.dp.toPx()
                    }
                    for (i in 0..marks) {
                        val x = i * pixelsPerCm / 10
                        val height = if (i % 10 == 0) 26.dp.toPx() else if (i % 5 == 0) 19.dp.toPx() else 12.dp.toPx()
                        drawLine(outline, Offset(x, 20.dp.toPx()), Offset(x, 20.dp.toPx() + height), 1.dp.toPx())
                        if (i % 10 == 0) drawContext.canvas.nativeCanvas.drawText((i / 10).toString(), x + 2.dp.toPx(), 66.dp.toPx(), labels)
                    }
                    for (x in listOf(first * size.width, second * size.width)) drawLine(primary, Offset(x, 8.dp.toPx()), Offset(x, 135.dp.toPx()), 2.dp.toPx())
                }
                Text("游标 A", style = MaterialTheme.typography.labelMedium)
                Slider(first, { first = it }, valueRange = 0f..1f)
                Text("游标 B", style = MaterialTheme.typography.labelMedium)
                Slider(second, { second = it }, valueRange = 0f..1f)
            }
        } }
        item { GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("5 cm 校准线", style = MaterialTheme.typography.titleMedium)
                Canvas(Modifier.fillMaxWidth().height(44.dp)) {
                    val line = pixelsPerCm * 5
                    drawLine(primary, Offset(0f, center.y), Offset(line.coerceAtMost(size.width), center.y), 3.dp.toPx())
                    drawLine(primary, Offset(0f, center.y - 10.dp.toPx()), Offset(0f, center.y + 10.dp.toPx()), 2.dp.toPx())
                    if (line <= size.width) drawLine(primary, Offset(line, center.y - 10.dp.toPx()), Offset(line, center.y + 10.dp.toPx()), 2.dp.toPx())
                }
                Text("调整比例直到线上两端与实体尺 5 cm 对齐；若末端超出屏幕，请减小比例。", style = MaterialTheme.typography.bodySmall)
                Slider(factor, { factor = it }, onValueChangeFinished = { preferences.edit().putFloat("factor", factor).apply() }, valueRange = .5f..2f)
                Text(String.format(Locale.ROOT, "校准比例 %.2f", factor))
                OutlinedButton(onClick = { factor = 1f; preferences.edit().putFloat("factor", 1f).apply() }) { Text("恢复系统密度") }
            }
        } }
    }
}
