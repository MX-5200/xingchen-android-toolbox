<?php
declare(strict_types=1);
$nonce = base64_encode(random_bytes(18));
header('Content-Type: text/html; charset=utf-8');
header("Content-Security-Policy: default-src 'none'; style-src 'nonce-{$nonce}'; script-src 'nonce-{$nonce}'; connect-src 'self'; form-action 'none'; frame-ancestors 'none'; base-uri 'none'");
header('Cache-Control: no-store');
header('X-Content-Type-Options: nosniff');
header('Referrer-Policy: no-referrer');
header('X-Frame-Options: DENY');
?>
<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>星辰 · AI 与积分管理</title>
<style nonce="<?=htmlspecialchars($nonce, ENT_QUOTES)?>">
:root{font:16px system-ui,sans-serif;color:#172d3d;background:#f3f6fa}body{margin:0}header{padding:22px max(16px,calc((100% - 1100px)/2));background:#17324d;color:#fff}main{max-width:1100px;margin:20px auto;padding:0 16px}h1{font-size:1.5rem;margin:0 0 8px}h2{font-size:1.15rem}a{color:#1769aa}header a{color:#d9edff}.card{background:#fff;padding:20px;border-radius:14px;margin:16px 0;box-shadow:0 2px 12px #15344a12}.row{display:flex;gap:12px;align-items:center;flex-wrap:wrap}.between{justify-content:space-between}.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(235px,1fr));gap:14px}.field{display:flex;flex-direction:column;gap:6px}.field small,.muted{color:#586d7d}.field small{font-size:.8rem}input,select,textarea,button{font:inherit;box-sizing:border-box;border:1px solid #bdcad5;border-radius:8px;padding:10px;max-width:100%;min-width:0}textarea{min-height:80px;resize:vertical}button{cursor:pointer;background:#1769aa;color:#fff;border:0}button:disabled{opacity:.55;cursor:wait}.secondary{background:#e6eef5;color:#17324d}.danger{background:#a62828}.actions{display:flex;gap:8px;flex-wrap:wrap;margin-top:14px}.hidden{display:none!important}.bad{color:#a62828}.good{color:#17623d}.note{border-left:4px solid #4b7fa6;background:#edf5fc;padding:12px}.scroll{overflow:auto}table{width:100%;border-collapse:collapse;font-size:.9rem}th,td{text-align:left;padding:10px;border-bottom:1px solid #dde5ec;vertical-align:top;overflow-wrap:anywhere}.nowrap{white-space:nowrap}#message{white-space:pre-wrap}dialog{border:0;border-radius:14px;max-width:680px;width:calc(100% - 52px);max-height:85vh;padding:22px;box-shadow:0 12px 60px #0005}dialog::backdrop{background:#122c4866}.metrics{font-weight:600;white-space:pre-wrap}.warning{background:#fff5df;padding:12px;border-radius:8px}.mono{font: .85rem ui-monospace,monospace}.checkbox{display:flex;align-items:center;gap:8px}.checkbox input{width:20px;height:20px}.inline-note{margin:8px 0}.empty{padding:16px;color:#586d7d}input:focus,select:focus,textarea:focus,button:focus,a:focus{outline:3px solid #93c2ee;outline-offset:2px}
</style></head><body>
<header><h1>星辰 · AI 与积分管理</h1><div>固定每次请求积分定价 · 每日签到以 UTC 日期结算</div><p><a href="/console.php">返回主后台</a></p></header>
<main>
<section id="signedOut" class="card"><h2>需要后台登录</h2><p id="loginMessage">请在同一浏览器标签页的主后台完成邮箱验证码登录，再返回此页。</p><a href="/console.php">前往主后台登录</a></section>
<div id="workspace" class="hidden">
<section class="card row between"><span id="identity"></span><div class="row"><button id="refresh" type="button" class="secondary">刷新</button><button id="logout" type="button" class="secondary">退出登录</button></div></section>
<p id="message" role="status" aria-live="polite"></p>
<section class="card"><h2>服务状态与默认配置</h2><p id="gatewayState" class="note"></p><p class="muted">每次请求按模型设置的整数积分收取，与上游 token 数量无关。失败或超时的预留积分退回；使用自定义服务的客户端不经过默认 AI 代理，也不消耗这里的积分。</p><div id="settings" class="grid"></div><div id="settingsActions" class="actions"></div></section>
<section class="card"><div class="row between"><h2>模型</h2><button id="createModel" type="button" class="hidden">新增模型</button></div><p id="modelPermission" class="muted"></p><p class="note">密钥由服务器私有环境配置提供。这里只使用别名；请勿把密钥填到模型名称、地址、模型 ID 或任何文本框中。</p><div id="models" class="scroll"></div></section>
<section id="creditSection" class="card hidden"><h2>用户积分调整</h2><p class="muted">仅开发者可调整积分。输入用户编号、整数差额和原因；每次调整带唯一请求编号并记录审计。负数只可扣除可用积分，处理中预留部分不受影响。</p><div class="grid"><label class="field">用户编号<input id="creditUser" maxlength="36" autocomplete="off" placeholder="用户 UUID v4"></label><label class="field">调整差额<input id="creditDelta" type="number" min="-1000000000" max="1000000000" step="1" placeholder="例如 20 或 -5"></label><label class="field">调整原因<textarea id="creditReason" maxlength="500" placeholder="必填，可供审计与用户积分记录查询"></textarea></label></div><div class="actions"><button id="queryCredits" type="button" class="secondary">查询积分</button><button id="prepareAdjustment" type="button">检查调整</button><button id="retryAdjustment" type="button" class="secondary hidden">查询 / 重试未确认调整</button></div><p id="creditStatus" class="metrics"></p><div id="adjustmentReview" class="warning hidden"></div></section>
</div>
<dialog id="modelDialog" aria-labelledby="modelDialogTitle"><h2 id="modelDialogTitle"></h2><div id="modelForm" class="grid"></div><p id="modelError" role="status" class="bad"></p><div class="actions"><button id="saveModel" type="button">保存模型</button><button id="cancelModel" type="button" class="secondary">取消</button></div></dialog>
<dialog id="retireDialog" aria-labelledby="retireTitle"><h2 id="retireTitle">下线模型</h2><p id="retireDescription"></p><p class="warning">模型下线后不能重新启用，历史积分账本与请求记录保留。需要再次开放时请新增模型。</p><div class="actions"><button id="confirmRetire" type="button" class="danger">确认下线</button><button id="cancelRetire" type="button" class="secondary">取消</button></div></dialog>
</main>
<script nonce="<?=htmlspecialchars($nonce, ENT_QUOTES)?>">
'use strict';
const $=id=>document.getElementById(id);
let token='',currentUser=null,models=[],settings=null,editor=null,retireTarget=null,loading=false;
let pendingAdjustment=null;
const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
function node(tag,text='',className=''){const el=document.createElement(tag);el.textContent=text;if(className)el.className=className;return el}
function notify(text,bad=false){$('message').textContent=text;$('message').className=bad?'bad':'good'}
function signedOut(text){token='';currentUser=null;sessionStorage.removeItem('x-token');$('workspace').classList.add('hidden');$('signedOut').classList.remove('hidden');$('loginMessage').textContent=text;if($('modelDialog').open)$('modelDialog').close();if($('retireDialog').open)$('retireDialog').close()}
function device(){const id=localStorage.getItem('x-device')||'';if(!UUID.test(id))throw Error('浏览器安装标识缺失，请返回主后台重新登录。');return id}
async function request(path,body=null,method=body===null?'GET':'POST'){
 const controller=new AbortController();const timer=setTimeout(()=>controller.abort(),20000);
 try{const headers={'Authorization':'Bearer '+token,'X-Xingchen-Device':device(),'X-Xingchen-App-Version':'admin-ai-web'};if(body!==null)headers['Content-Type']='application/json';
 const response=await fetch('/api/v1'+path,{method,headers,body:body===null?undefined:JSON.stringify(body),cache:'no-store',credentials:'omit',redirect:'error',signal:controller.signal});
 let data;try{data=await response.json()}catch{throw Error('服务响应格式无效；写入结果可能尚未确认，请先刷新查询。')}
 if(!response.ok||data.ok!==true){const error=Error(data.message||('请求失败（HTTP '+response.status+'）'));error.status=response.status;error.code=data.error;if(response.status===401)signedOut('登录状态已失效，请返回主后台重新登录。');throw error}
 return data;
 }catch(error){if(error.name==='AbortError')throw Error('请求超时，写入结果未确认，请先刷新查询。');throw error}finally{clearTimeout(timer)}
}
function action(label,work,className='secondary'){const button=node('button',label,className);button.type='button';button.addEventListener('click',async()=>{button.disabled=true;try{await work()}catch(error){notify(error.message,true)}finally{button.disabled=false}});return button}
function integer(raw,min,max,label){if(!/^-?\d+$/.test(raw))throw Error(label+'必须为整数');const value=Number(raw);if(!Number.isSafeInteger(value)||value<min||value>max)throw Error(label+'超出允许范围');return value}
function field(label,control,description=''){const wrap=node('label','','field');wrap.append(node('span',label),control);if(description)wrap.append(node('small',description));return wrap}
function input(value='',type='text',maxLength=0){const control=document.createElement('input');control.type=type;control.value=String(value);if(maxLength)control.maxLength=maxLength;control.autocomplete='off';return control}
function checkbox(value){const control=document.createElement('input');control.type='checkbox';control.checked=value===true;return control}
function showCredit(result){$('creditStatus').textContent='可用积分：'+result.balance+'\n处理中预留：'+result.reserved_credits}
function renderSettings(){
 const host=$('settings');host.replaceChildren();$('settingsActions').replaceChildren();
 $('gatewayState').textContent=settings.gateway_enabled?'默认 AI 网关已由服务器配置启用。':'默认 AI 网关当前关闭。请由主机维护者配置上游允许列表和环境密钥，再在服务器私有配置中启用。';
 const reward=input(settings.daily_checkin_reward,'number');reward.min='0';reward.max='1000000';reward.step='1';reward.disabled=currentUser.role!=='developer';
 const select=document.createElement('select');const empty=node('option','未指定默认模型');empty.value='';select.append(empty);
 for(const model of models.filter(m=>m.enabled&&!m.retired_at)){const option=node('option',model.name+' · '+model.price_credits+' 积分/次');option.value=model.id;select.append(option)}
 select.value=settings.default_model_id||'';select.disabled=currentUser.role!=='developer';host.append(field('每日签到奖励（整数积分）',reward,'UTC 每日限领取一次；改动仅影响尚未签到的用户。'),field('默认模型',select));
 if(currentUser.role==='developer')$('settingsActions').append(action('保存默认配置',async()=>{const body={daily_checkin_reward:integer(reward.value,0,1000000,'签到奖励'),default_model_id:select.value||null};await request('/developer/ai/settings',body,'PATCH');notify('默认配置已保存');await refresh()},''));
}
function renderModels(){
 const host=$('models');host.replaceChildren();$('createModel').classList.toggle('hidden',currentUser.role!=='developer');
 $('modelPermission').textContent=currentUser.role==='developer'?'开发者可新增模型、设置协议与固定价格、引用密钥别名和下线模型。':'管理员可查看模型、调整显示名称与启用状态；价格、上游地址、密钥别名和积分调整由开发者管理。';
 if(!models.length){host.append(node('p','尚未配置模型。','empty'));return}
 const table=document.createElement('table');const heading=document.createElement('tr');for(const label of ['模型','价格','协议 / 状态','操作'])heading.append(node('th',label));table.append(heading);
 for(const model of models){const row=document.createElement('tr');const name=node('td');name.append(node('strong',model.name),node('div',model.id,'mono'));if(currentUser.role==='developer'){name.append(node('div','上游模型：'+model.provider_model,'muted'),node('div','密钥别名：'+model.secret_alias,'muted'))}
 row.append(name,node('td',model.price_credits+' 积分 / 次'),node('td',model.protocol+'\n'+(model.retired_at?'已下线':model.enabled?'已启用':'已停用')));const buttons=node('td');if(!model.retired_at){buttons.append(action('编辑',()=>openEditor(model)));if(currentUser.role==='developer')buttons.append(action('下线',()=>{retireTarget=model;$('retireDescription').textContent='模型：'+model.name+'（'+model.id+'）';$('retireDialog').showModal()},'danger'))}row.append(buttons);table.append(row)}host.append(table)
}
async function refresh(){if(loading)return;loading=true;$('refresh').disabled=true;try{const [modelData,settingData]=await Promise.all([request('/admin/ai/models'),request('/admin/ai/settings')]);models=modelData.models;settings=settingData;renderModels();renderSettings()}finally{loading=false;$('refresh').disabled=false}}
function openEditor(model=null){
 const developer=currentUser.role==='developer';if(!developer&&!model)throw Error('仅开发者可新增模型');editor={model,controls:{}};const form=$('modelForm');form.replaceChildren();$('modelError').textContent='';$('modelDialogTitle').textContent=model?'编辑模型':'新增模型';
 const add=(key,label,control,description='')=>{editor.controls[key]=control;form.append(field(label,control,description))};
 add('name','显示名称',input(model?.name||'', 'text',80));add('enabled','启用模型',checkbox(model?.enabled||false));
 if(developer){const protocol=document.createElement('select');for(const p of ['openai_chat','openai_responses','anthropic','gemini']){const option=node('option',p);option.value=p;protocol.append(option)}protocol.value=model?.protocol||'openai_chat';add('protocol','上游协议',protocol);
 add('base_url','HTTPS 基础地址',input(model?.base_url||'', 'url',1000),'例如 https://api.openai.com/v1；服务端自动补齐协议路径，只允许服务器预先允许的域名。');
 add('provider_model','上游模型 ID',input(model?.provider_model||'', 'text',128));add('secret_alias','服务器密钥别名',input(model?.secret_alias||'', 'text',64),'例如 openai；只填写服务器 ai_provider_keys 中已配置的别名。');
 const price=input(model?.price_credits??1,'number');price.min='0';price.max='1000000';price.step='1';add('price_credits','每次请求价格（整数积分）',price,'固定每次请求计费，不按 token 计费。0 表示免费，仍受频率限制。');
 const output=input(model?.max_output_tokens??1024,'number');output.min='1';output.max='4096';output.step='1';add('max_output_tokens','上游最大输出 token 参数',output,'仅为上游输出上限，不参与积分计算。')}
 $('modelDialog').showModal();editor.controls.name.focus();
}
$('saveModel').addEventListener('click',async()=>{const button=$('saveModel');button.disabled=true;$('modelError').textContent='';try{if(!editor)throw Error('编辑会话已关闭');const c=editor.controls;const body={name:c.name.value.trim(),enabled:c.enabled.checked};if(currentUser.role==='developer')Object.assign(body,{protocol:c.protocol.value,base_url:c.base_url.value.trim(),provider_model:c.provider_model.value.trim(),secret_alias:c.secret_alias.value.trim(),price_credits:integer(c.price_credits.value,0,1000000,'模型价格'),max_output_tokens:integer(c.max_output_tokens.value,1,4096,'输出上限')});
 if(editor.model)await request('/admin/ai/models/'+editor.model.id,body,'PATCH');else await request('/developer/ai/models',body);$('modelDialog').close();editor=null;notify('模型已保存');await refresh()}catch(error){$('modelError').textContent=error.message}finally{button.disabled=false}});
$('cancelModel').addEventListener('click',()=>{$('modelDialog').close();editor=null});$('createModel').addEventListener('click',()=>openEditor());
$('confirmRetire').addEventListener('click',async()=>{const button=$('confirmRetire');button.disabled=true;try{if(!retireTarget)return;await request('/developer/ai/models/'+retireTarget.id+'/retire',{});$('retireDialog').close();retireTarget=null;notify('模型已下线');await refresh()}catch(error){notify(error.message,true)}finally{button.disabled=false}});$('cancelRetire').addEventListener('click',()=>{$('retireDialog').close();retireTarget=null});
$('queryCredits').addEventListener('click',async()=>{const button=$('queryCredits');button.disabled=true;try{const id=$('creditUser').value.trim();if(!UUID.test(id))throw Error('请输入有效用户 UUID v4');showCredit(await request('/developer/ai/users/'+id+'/credits'))}catch(error){notify(error.message,true)}finally{button.disabled=false}});
function retainPending(){if(pendingAdjustment)sessionStorage.setItem('x-ai-credit-pending',JSON.stringify(pendingAdjustment));else sessionStorage.removeItem('x-ai-credit-pending');$('retryAdjustment').classList.toggle('hidden',!pendingAdjustment)}
async function submitAdjustment(){if(!pendingAdjustment)return;const pending=pendingAdjustment;try{const result=await request('/developer/ai/users/'+pending.user_id+'/credits',pending.body);showCredit(result);pendingAdjustment=null;retainPending();$('adjustmentReview').replaceChildren();$('adjustmentReview').classList.add('hidden');notify(result.replayed?'该调整已执行，已核对相同请求编号。':'积分调整已完成并记录审计。')}catch(error){if(error.status>=400&&error.status<500){pendingAdjustment=null;retainPending();throw Error(error.message+' 本次调整未获准执行。')}retainPending();throw Error(error.message+' 本次编号 '+pending.body.request_id+' 已保留，请使用“查询 / 重试未确认调整”，避免重复调整。')}}
$('prepareAdjustment').addEventListener('click',()=>{try{if(pendingAdjustment)throw Error('请先处理上次未确认调整；不要为同一调整生成新编号。');const userId=$('creditUser').value.trim();if(!UUID.test(userId))throw Error('请输入有效用户 UUID v4');const delta=integer($('creditDelta').value,-1000000000,1000000000,'积分差额');if(delta===0)throw Error('积分差额不能为零');const reason=$('creditReason').value.trim();if(!reason||reason.length>500)throw Error('请填写 1 至 500 字调整原因');const review=$('adjustmentReview');review.replaceChildren(node('p','请核对：用户 '+userId+'，'+(delta>0?'增加 ':'扣除 ')+Math.abs(delta)+' 积分。'),node('p','原因：'+reason));review.classList.remove('hidden');review.append(action('确认执行积分调整',async()=>{if(pendingAdjustment)throw Error('本次调整已提交，请先查询。');pendingAdjustment={actor_id:currentUser.id,user_id:userId,body:{request_id:crypto.randomUUID(),delta,reason}};retainPending();await submitAdjustment()},'danger'),action('取消',()=>{review.replaceChildren();review.classList.add('hidden')}))}catch(error){notify(error.message,true)}});
$('retryAdjustment').addEventListener('click',async()=>{const button=$('retryAdjustment');button.disabled=true;try{await submitAdjustment()}catch(error){notify(error.message,true)}finally{button.disabled=false}});
$('refresh').addEventListener('click',()=>refresh().catch(error=>notify(error.message,true)));
$('logout').addEventListener('click',async()=>{try{await request('/auth/logout',{})}catch(error){notify(error.message,true)}finally{signedOut('已退出，请返回主后台重新登录。')}});
(async()=>{try{token=sessionStorage.getItem('x-token')||'';if(!token)return;const data=await request('/auth/me');currentUser=data.user;if(!['admin','developer'].includes(currentUser.role)){signedOut('当前账号没有后台管理权限。');return}$('signedOut').classList.add('hidden');$('workspace').classList.remove('hidden');$('identity').textContent=currentUser.email+' · '+(currentUser.role==='developer'?'开发者':'管理员');$('creditSection').classList.toggle('hidden',currentUser.role!=='developer');try{const stored=JSON.parse(sessionStorage.getItem('x-ai-credit-pending')||'null');if(stored&&stored.actor_id===currentUser.id&&UUID.test(stored.user_id)&&UUID.test(stored.body?.request_id)){pendingAdjustment=stored;$('creditUser').value=stored.user_id;$('creditDelta').value=stored.body.delta;$('creditReason').value=stored.body.reason;retainPending();notify('存在未确认的积分调整，请先查询 / 重试相同编号。',true)}}catch{}await refresh()}catch(error){$('loginMessage').textContent=error.message;notify(error.message,true)}})();
</script></body></html>
