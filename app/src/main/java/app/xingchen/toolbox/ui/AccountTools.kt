package app.xingchen.toolbox.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Codes and email remain in composition memory, never SavedState or logs. */
@Composable
internal fun AccountDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var user by remember { mutableStateOf<XingchenAccount?>(null) }
    var privacy by remember { mutableStateOf<XingchenPrivacy?>(null) }
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(false) }
    var agreed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(emptyList<String>()) }
    val statsPrefs = remember { context.getSharedPreferences("xingchen_backend_v1", android.content.Context.MODE_PRIVATE) }
    var statsEnabled by remember { mutableStateOf(statsPrefs.getBoolean("statistics_opt_in", false)) }
    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "操作失败，请重试" }
            finally { busy = false }
        }
    }
    LaunchedEffect(Unit) {
        user = XingchenBackend.currentAccount(context)
        try { privacy = XingchenBackend.privacy(context) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "账号服务暂不可用。离线工具仍可使用。" }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("账号与反馈") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("账号仅用于联网服务；未登录或服务不可用时，本机离线工具仍可使用。")
            Row {
                Switch(statsEnabled, { enabled -> statsEnabled = enabled; statsPrefs.edit().putBoolean("statistics_opt_in", enabled).apply() })
                Text("可选汇总统计：只提交入口/公告事件计数，不包含输入内容。服务器鉴权后只保留汇总数量。默认关闭。")
            }
            if (user == null) {
                privacy?.let { p -> Text(p.items.joinToString("\n\n"), style = MaterialTheme.typography.bodySmall) }
                Row { Checkbox(agreed, { agreed = it }, enabled = !busy); Text("我已阅读并同意上述隐私说明") }
                Row {
                    FilterChip(!register, { register = false; code = "" }, label = { Text("登录") }, enabled = !busy)
                    Spacer(Modifier.width(8.dp))
                    FilterChip(register, { register = true; code = "" }, label = { Text("注册") }, enabled = !busy)
                }
                Text(
                    if (register) "首次使用此邮箱（包括初始化首位开发者）请选择“注册”，输入验证码完成开通；之后再选“登录”。"
                    else "首次使用此邮箱或初始化首位开发者，请先切换到“注册”完成邮箱验证。若提示请求过于频繁，请等待限流解除后再试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(email, { email = it.take(254) }, label = { Text("邮箱") }, singleLine = true, enabled = !busy)
                Button(enabled = agreed && privacy != null && email.isNotBlank() && !busy, onClick = {
                    perform { XingchenBackend.requestCode(context, email, register, privacy!!.version); message = "验证码已发送，10 分钟内有效" }
                }) { Text("发送验证码") }
                OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, label = { Text("6 位邮箱验证码") }, singleLine = true, enabled = !busy)
                Button(enabled = agreed && privacy != null && code.length == 6 && !busy, onClick = {
                    perform { user = XingchenBackend.authenticate(context, email, code, register, privacy!!.version); code = ""; message = "已登录" }
                }) { Text(if (register) "注册并登录" else "登录") }
            } else {
                Text("${user!!.email}\n角色：${user!!.role}")
                TextButton(enabled = !busy, onClick = { perform { XingchenBackend.logout(context); user = null; message = "已退出登录" } }) { Text("退出登录") }
                Text("意见反馈", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(feedback, { feedback = it.take(4000) }, label = { Text("问题或建议（请勿填写密码等敏感信息）") }, minLines = 3, enabled = !busy)
                Button(enabled = !busy && feedback.isNotBlank(), onClick = { perform {
                    XingchenBackend.submitFeedback(context, "suggestion", feedback); feedback = ""; message = "反馈已提交"
                } }) { Text("提交反馈") }
                TextButton(enabled = !busy, onClick = { perform { history = XingchenBackend.feedbackHistory(context) } }) { Text("我的反馈与回复") }
                history.forEach { Text(it, style = MaterialTheme.typography.bodySmall); HorizontalDivider() }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotBlank()) Text(message)
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}

@Composable
internal fun NoticesDialog(notices: List<XingchenNotice>, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("公告") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (notices.isEmpty()) Text("暂无公告；服务不可用时无法取得最新公告。")
            notices.forEach { notice ->
                Text(notice.title, style = MaterialTheme.typography.titleMedium)
                Text(notice.body)
                Text(notice.updatedAt, style = MaterialTheme.typography.labelSmall)
                HorizontalDivider()
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}
