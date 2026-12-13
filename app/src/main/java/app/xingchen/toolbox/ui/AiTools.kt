package app.xingchen.toolbox.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Conversation stays in memory; no automatic transcript upload or backup. */
@Composable
internal fun AiDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var custom by remember { mutableStateOf(false) }
    var protocol by remember { mutableStateOf(AiProtocol.OPENAI_CHAT) }
    var endpoint by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selected by remember { mutableStateOf("") }
    var balance by remember { mutableStateOf("尚未查询") }
    var reward by remember { mutableStateOf(0L) }
    var ledger by remember { mutableStateOf(emptyList<String>()) }
    var ledgerCursor by remember { mutableStateOf<Long?>(null) }
    var ledgerLoaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var turns by remember { mutableStateOf(emptyList<AiTurn>()) }
    var agree by remember { mutableStateOf(false) }
    val aiPrefs = remember { context.getSharedPreferences("xingchen_ai_requests", android.content.Context.MODE_PRIVATE) }
    var pendingRequest by remember { mutableStateOf(aiPrefs.getString("pending_id", null)) }
    var unresolved by remember { mutableStateOf(pendingRequest != null) }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "AI 请求失败" }
            finally { busy = false }
        }
    }
    suspend fun refresh() {
        val credit = XingchenBackend.aiCall(context, "/ai/credits")
        balance = credit.optLong("balance").toString(); reward = credit.optLong("checkin_reward")
        val listing = XingchenBackend.aiCall(context, "/ai/models")
        val data = listing.optJSONArray("models") ?: JSONArray()
        models = (0 until data.length()).map { data.getJSONObject(it) }
        if (models.none { it.optString("id") == selected }) {
            val preferred = listing.optString("default_model_id")
            selected = models.firstOrNull { it.optString("id") == preferred }?.optString("id")
                ?: models.firstOrNull()?.optString("id").orEmpty()
        }
    }
    LaunchedEffect(Unit) {
        try { CustomAiClient.load(context)?.let { endpoint = it.endpoint; model = it.model; protocol = it.protocol; key = it.key } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "本地 AI 配置无法解密，请重新设置" }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("AI 助手") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("AI 回答可能出错，请自行核实。内容会发往所选服务，不要输入密码、验证码或敏感资料。对话关闭后清除。")
            Row { Checkbox(agree, { agree = it }, enabled = !busy); Text("我同意将本次对话发送给所选 AI 服务") }
            Row {
                FilterChip(!custom, { custom = false; turns = emptyList() }, label = { Text("默认 AI") }, enabled = !busy)
                Spacer(Modifier.width(8.dp))
                FilterChip(custom, { custom = true; turns = emptyList() }, label = { Text("自定义 API") }, enabled = !busy)
            }
            if (custom) {
                Text("使用自己的服务额度，不消耗星辰额度。密钥仅在本机加密保存；仍需登录以检查联网权限。填写完整请求端点，Gemini 地址需包含模型路径。", style = MaterialTheme.typography.bodySmall)
                AiProtocol.entries.forEach { p -> FilterChip(protocol == p, { protocol = p }, label = { Text(p.label) }, enabled = !busy) }
                OutlinedTextField(endpoint, { endpoint = it.take(2000) }, label = { Text("完整 HTTPS 接口地址（不含查询参数）") }, enabled = !busy)
                OutlinedTextField(model, { model = it.take(200) }, label = { Text("模型 ID") }, enabled = !busy)
                OutlinedTextField(key, { key = it.take(4096) }, label = { Text("API 密钥") }, visualTransformation = PasswordVisualTransformation(), enabled = !busy)
                Row {
                    TextButton(onClick = { perform { CustomAiClient.save(context, CustomAiConfig(endpoint, model, protocol, key)); message = "配置已在本机加密保存" } }, enabled = !busy) { Text("保存配置") }
                    TextButton(onClick = { perform { CustomAiClient.clear(context); key = ""; message = "已删除本机配置" } }, enabled = !busy) { Text("删除配置") }
                }
            } else {
                Text("额度余额：$balance")
                Row {
                    TextButton(onClick = { perform { refresh(); message = "余额与模型已更新" } }, enabled = !busy) { Text("查询额度与模型") }
                    TextButton(onClick = { perform { XingchenBackend.aiCall(context, "/ai/checkin", JSONObject()); refresh(); message = "签到完成，同一天仅领取一次" } }, enabled = !busy) { Text("每日签到") }
                }
                TextButton(enabled = !busy && (!ledgerLoaded || ledgerCursor != null), onClick = { perform {
                    val suffix = ledgerCursor?.let { "?before=$it" }.orEmpty()
                    val page = XingchenBackend.aiCall(context, "/ai/credits/ledger$suffix")
                    val entries = page.optJSONArray("entries") ?: JSONArray()
                    val rows = (0 until entries.length()).map { index ->
                        val row = entries.getJSONObject(index)
                        val kind = when (row.optString("kind")) { "checkin" -> "签到"; "reserve" -> "请求预留"; "refund" -> "退款"; "adjustment" -> "后台调整"; else -> "额度变动" }
                        "${row.optString("created_at")} · $kind · ${row.optLong("delta")} · 余额 ${row.optLong("balance_after")}"
                    }
                    ledger = (ledger + rows).takeLast(300)
                    ledgerCursor = if (page.isNull("next_before")) null else page.optLong("next_before").takeIf { it > 0 }
                    ledgerLoaded = true
                    if (ledger.isEmpty()) message = "暂无额度流水"
                } }) { Text(if (ledgerLoaded) "加载更早额度流水" else "查看额度流水") }
                ledger.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (reward > 0) Text("每日签到奖励 $reward 额度，按服务器 UTC 日期结算", style = MaterialTheme.typography.bodySmall)
                models.forEach { m -> FilterChip(selected == m.optString("id"), { selected = m.optString("id") }, label = { Text("${m.optString("name")} · ${m.optLong("price_credits")} 额度/次") }, enabled = !busy) }
                Text("默认 AI 按每次请求的固定额度价格扣费；请求先预留额度，失败会按服务端状态退款。网络结果不明时请查询请求状态，不要重复发送。", style = MaterialTheme.typography.bodySmall)
                pendingRequest?.let { id -> TextButton(enabled = !busy, onClick = { perform {
                    val status = try { XingchenBackend.aiCall(context, "/ai/requests/$id") }
                    catch (e: BackendProblem) {
                        if (e.status == 404) { unresolved = false; pendingRequest = null; aiPrefs.edit().remove("pending_id").commit() }
                        throw e
                    }
                    val state = status.optString("status")
                    if (state in setOf("succeeded", "refunded")) { unresolved = false; aiPrefs.edit().remove("pending_id").commit() }
                    message = "上次请求：$state；历史结果不在服务器长期保存"; refresh()
                } }) { Text("查询上次请求状态") } }
            }
            turns.forEach { turn -> Text("${if (turn.role == "user") "你" else "AI"}：${turn.text}") }
            OutlinedTextField(prompt, { prompt = it.take(4000) }, label = { Text("输入问题") }, minLines = 2, enabled = !busy)
            Row {
                Button(enabled = agree && !busy && prompt.isNotBlank() && (custom || (selected.isNotBlank() && !unresolved)), onClick = { perform {
                    val outgoing = AiWire.boundedContext(turns, prompt)
                    val answer = if (custom) CustomAiClient.generate(context, CustomAiConfig(endpoint, model, protocol, key), outgoing)
                    else {
                        val id = UUID.randomUUID().toString(); pendingRequest = id; unresolved = true
                        check(aiPrefs.edit().putString("pending_id", id).commit()) { "请求标识未保存，未发送" }
                        val messages = JSONArray().apply { outgoing.forEach { put(JSONObject().put("role", it.role).put("content", it.text)) } }
                        val response = XingchenBackend.aiCall(context, "/ai/generate", JSONObject().put("request_id", id).put("model_id", selected).put("messages", messages))
                        balance = response.optLong("balance").toString()
                        if (response.optString("status") in setOf("succeeded", "refunded")) { unresolved = false; aiPrefs.edit().remove("pending_id").commit() }
                        val text = response.optString("text")
                        check(response.optString("status") == "succeeded" && text.isNotBlank()) { "请求状态：${response.optString("status")}，请查询请求状态" }; text
                    }
                    turns = outgoing + AiTurn("assistant", answer); prompt = ""; message = ""
                } }) { Text("发送") }
                TextButton(enabled = !busy, onClick = { turns = emptyList(); prompt = "" }) { Text("新对话") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotBlank()) Text(message)
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}
