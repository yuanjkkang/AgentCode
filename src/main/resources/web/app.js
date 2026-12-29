const state={sessions:[],active:null,metrics:{},evaluation:null,reflections:null,events:[],transcript:[],contextWindow:0,todoMode:'current',railView:'overview',boardMode:'session',reflectionMode:'session',evaluationDay:'',evaluationTimeScale:'auto',expandedSessions:new Set(),userQuestionDismissed:null,userQuestionSuppressedSession:null,treeReady:false,gitAvailable:false,rootChangedFiles:0,workspace:'',worktrees:[],worktreeGraph:null,pendingApprovals:[],pendingReviews:[],pendingPlanConfirm:[],pendingDeliveryConfirm:[],pendingSecretReads:[],pendingCommandApproval:[],mcpStatus:null,turnActivity:null,turnStartedAt:0}
const reviewUi={current:null,busy:false,expanded:false}
const planConfirmUi={current:null,busy:false}
const deliveryConfirmUi={current:null,busy:false}
const secretReadUi={current:null,busy:false}
const commandApprovalUi={current:null,busy:false}
const boardUi={signature:'',reflectionScrollTop:0}
let worktreeGraphState='idle'
let worktreeGraphScrollTop=0
let selectedGraphBranch=''
let worktreeUiSignature=''
const transcriptUi={session:null,signature:'',pinned:true,turns:[]}
const configUi={loaded:false,exploreModelLocked:false,effort:'default',exploreModel:''}
const gitUi={session:null,status:null,busy:false,notice:'',error:false,previewKind:'git',memoryItems:[],previewSession:null,previewPath:null,previewDisplayPath:null,previewProtected:false,previewStaged:false,previewCanDiff:true,previewMode:'diff',previewContent:'',previewLoading:false,previewRequest:0,previewRenderedHtml:'',previewLine:0,previewView:'source',previewError:false}
const permissionUi={current:null,busy:false}
const $=s=>document.querySelector(s)
const iconPaths={
  folder:'<path d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"/>',
  file:'<path d="M14.5 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7.5Z"/><path d="M14 2v6h6"/>',
  'arrow-up':'<path d="m5 12 7-7 7 7"/><path d="M12 19V5"/>',
  'square':'<rect width="12" height="12" x="6" y="6" rx="1.5"/>',
  'message-plus':'<path d="M21 15a4 4 0 0 1-4 4H8l-5 3V7a4 4 0 0 1 4-4h10a4 4 0 0 1 4 4Z"/><path d="M12 7v6M9 10h6"/>',
  'panel-left':'<rect width="18" height="18" x="3" y="3" rx="2"/><path d="M9 3v18"/>',
  'panel-right':'<rect width="18" height="18" x="3" y="3" rx="2"/><path d="M15 3v18"/>',
  files:'<path d="M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z"/><path d="M14 2v6h6M9 13h6M9 17h4"/>',
  settings:'<path d="M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.38a2 2 0 0 0-.73-2.73l-.15-.09a2 2 0 0 1-1-1.74v-.51a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2Z"/><circle cx="12" cy="12" r="3"/>',
  key:'<circle cx="7.5" cy="15.5" r="5.5"/><path d="m21 2-9.6 9.6M15 7l2 2M18 4l2 2"/>',
  github:'<path d="M15 22v-4a4.8 4.8 0 0 0-1-3.5c3.3-.4 6.8-1.6 6.8-7A5.4 5.4 0 0 0 19.4 4 5 5 0 0 0 19.3.5S18.2.1 15 1.8a13.4 13.4 0 0 0-7 0C4.8.1 3.7.5 3.7.5A5 5 0 0 0 3.6 4a5.4 5.4 0 0 0-1.4 3.7c0 5.4 3.5 6.6 6.8 7A4.8 4.8 0 0 0 8 18v4M8 19c-3 .9-3-1.5-4-2"/>',
  activity:'<path d="M3 12h4l3-9 4 18 3-9h4"/>',
  'git-branch':'<line x1="6" x2="6" y1="3" y2="15"/><circle cx="18" cy="6" r="3"/><circle cx="6" cy="18" r="3"/><path d="M18 9a9 9 0 0 1-9 9"/>',
  trash:'<path d="M3 6h18M8 6V4h8v2m3 0-1 15H6L5 6M10 11v6M14 11v6"/>'
}
const iconSvg=name=>`<svg class="ui-icon" aria-hidden="true" viewBox="0 0 24 24">${iconPaths[name]||''}</svg>`
$('.send').innerHTML=iconSvg('arrow-up')
$('.brand-mark').remove();$('.brand span').remove();$('.brand strong').textContent='AgentCode'
$('.view-switch').insertAdjacentHTML('beforeend','<button class="view" data-view="map">地图</button>')
$('#chat-view').insertAdjacentHTML('beforebegin','<div id="map-view" class="view-panel hidden"><div id="map-canvas" class="map-canvas"></div></div>')
$('.shell').insertAdjacentHTML('beforeend',`<aside id="right-rail" class="right-rail"><div class="rail-toolbar"><button id="toggle-right" class="rail-icon" title="收起右栏" aria-label="收起右栏">${iconSvg('panel-right')}</button><button class="rail-icon rail-tab active" data-rail-view="overview" title="运行概览" aria-label="运行概览">${iconSvg('activity')}</button><button class="rail-icon rail-tab" data-rail-view="files" title="本轮文件" aria-label="本轮文件">${iconSvg('files')}</button><button class="rail-icon rail-tab" data-rail-view="worktrees" title="Git Worktree" aria-label="Git Worktree">${iconSvg('git-branch')}</button><button class="rail-icon rail-tab" data-rail-view="config" title="模型配置" aria-label="模型配置">${iconSvg('settings')}</button><button class="rail-icon rail-tab" data-rail-view="key" title="切换 API Key" aria-label="切换 API Key">${iconSvg('key')}</button><a class="rail-icon" href="https://github.com/yuanjkkang/AgentCode" target="_blank" rel="noreferrer" title="打开 GitHub" aria-label="打开 GitHub">${iconSvg('github')}</a></div><div class="rail-panels"><div id="rail-overview" class="rail-view"><div class="rail-title">Token 用量</div><div id="rail-token" class="rail-card token-card"><div class="token-numbers"><b>0</b><span>/ 0 tokens</span></div><div class="token-track"><div id="token-fill" class="token-fill"></div></div><div id="token-caption" class="token-caption">等待上下文统计</div></div><div class="rail-section-head"><div class="rail-title">Todo</div><div class="todo-tabs"><button class="todo-tab active" data-todo-view="current">当前</button><button class="todo-tab" data-todo-view="history">历史</button></div></div><div id="rail-todo" class="rail-card todo-list">加载中…</div><div class="rail-title">本轮状态</div><div id="rail-eval" class="rail-card">事件、工具和错误会持续记录</div><div class="rail-title">MCP 状态</div><div id="rail-mcp" class="rail-card">选择会话后显示</div><button id="export-trace" class="rail-action">导出当前 Trace</button></div><div id="rail-files" class="rail-view hidden"><div class="rail-view-head"><b>本轮文件</b><span>选中会话的执行目录</span></div><div id="rail-files-list" class="file-list"></div><pre id="file-preview" class="file-preview hidden"></pre></div><div id="rail-worktrees" class="rail-view hidden"><div class="rail-view-head"><b>Git Worktree</b><span>会话与代码分支</span></div><div id="rail-worktree-current"></div><div class="rail-title worktree-list-title">仓库工作区</div><div id="rail-worktree-list" class="worktree-list"></div></div><div id="rail-config" class="rail-view hidden"><div class="rail-view-head"><b>模型配置</b><span>保存后下一轮生效</span></div><form id="config-form" class="rail-form"><label>协议<select id="config-protocol"><option value="anthropic">Anthropic 兼容</option><option value="openai">OpenAI 兼容</option><option value="mock">Mock</option></select></label><label>模型<input id="config-model" required></label><label>Base URL<input id="config-base-url" placeholder="https://api.example.com"></label><div class="rail-form-grid"><label>上下文窗口<input id="config-context" type="number" min="1"></label><label>最大输出<input id="config-output" type="number" min="1"></label></div><label>推理强度<select id="config-effort" aria-describedby="config-effort-hint"><option value="default">跟随模型（默认）</option><option value="low">低</option><option value="medium">中</option><option value="high">高</option><option value="auto">自动</option></select><small id="config-effort-hint" class="config-hint"></small></label><label>探索模型<input id="config-explore-model" autocomplete="off" spellcheck="false" placeholder="留空则使用会话模型" aria-describedby="config-explore-hint"><small id="config-explore-hint" class="config-hint"></small></label><label class="check-label"><input id="config-strip-thinking" type="checkbox">请求时移除 thinking</label><label class="check-label"><input id="config-openai-images" type="checkbox">OpenAI 兼容看图</label><button type="submit" class="rail-primary">保存配置</button><div id="config-status" class="form-status"></div></form></div><div id="rail-key" class="rail-view hidden"><div class="rail-view-head"><b>API Key</b><span id="key-hint">尚未配置</span></div><form id="key-form" class="rail-form"><label>新的 Key<input id="key-value" type="password" autocomplete="new-password" placeholder="输入后将覆盖当前 Key"></label><button type="submit" class="rail-primary">保存并切换</button><button id="clear-key" type="button" class="rail-secondary">清除 Key</button><div id="key-status" class="form-status"></div></form></div></div></aside>`)
$('#rail-worktree-current').insertAdjacentHTML('afterend','<section id="git-manager" class="git-manager"><div class="rail-empty">选择会话后管理 Git 状态</div></section>')
$('.worktree-list-title').textContent='分支轨迹'
document.body.insertAdjacentHTML('beforeend',`<dialog id="fork-dialog" class="fork-dialog"><form id="fork-form"><div class="fork-kicker">创建会话分支</div><h2 id="fork-heading">选择代码工作区</h2><p class="fork-intro">对话上下文总会继承；代码目录可以共享，也可以使用独立 Git Worktree。</p><input id="fork-parent" type="hidden"><div class="fork-fields"><label>会话名称<input id="fork-title" maxlength="80" required></label><label>Git 分支名称<div class="branch-input"><span>agentcode/</span><input id="fork-branch" maxlength="80" placeholder="自动生成"></div></label></div><label class="fork-choice"><input type="radio" name="fork-mode" value="isolated" checked><span class="fork-choice-icon">${iconSvg('git-branch')}</span><span><b>隔离工作区 <em>推荐</em></b><small>创建独立 Git 分支与 Worktree，适合并行修改代码。</small></span></label><label class="fork-choice"><input type="radio" name="fork-mode" value="shared"><span class="fork-choice-icon">${iconSvg('folder')}</span><span><b>共享当前工作区</b><small>只分叉对话上下文，不创建新的代码目录。</small></span></label><div id="fork-warning" class="fork-warning hidden"></div><div id="fork-error" class="fork-error"></div><div class="fork-actions"><button id="fork-cancel" type="button" class="rail-secondary">取消</button><button id="fork-submit" type="submit" class="rail-primary">创建分支</button></div></form></dialog><dialog id="delete-dialog" class="fork-dialog delete-dialog"><form id="delete-form"><div class="fork-kicker danger">删除会话</div><h2 id="delete-heading">确认删除</h2><p id="delete-description" class="fork-intro"></p><input id="delete-session-id" type="hidden"><label id="delete-force-row" class="delete-force hidden"><input id="delete-force" type="checkbox"><span><b>强制删除代码分支</b><small>将丢弃未提交修改或尚未合并的提交，此操作无法撤销。</small></span></label><div id="delete-error" class="fork-error"></div><div class="fork-actions"><button id="delete-cancel" type="button" class="rail-secondary">取消</button><button id="delete-submit" type="submit" class="danger-button">删除</button></div></form></dialog>`)
document.body.insertAdjacentHTML('beforeend',`<dialog id="git-file-dialog" class="git-file-dialog"><div class="git-file-shell"><header class="git-file-header"><div class="git-file-identity"><span>${iconSvg('file')}</span><div><b id="git-file-name">文件</b><small id="git-file-context">当前工作区</small></div></div><div class="git-file-actions"><button id="git-file-copy" type="button">复制</button><button id="git-file-close" type="button" class="git-file-close" aria-label="关闭">×</button></div></header><nav class="git-file-tabs" aria-label="文件查看方式"><button class="active" data-git-preview="diff">Diff</button><button class="hidden" data-git-preview="rendered">排版</button><button data-git-preview="file">完整文件</button></nav><main id="git-file-content" class="git-file-content"><div class="git-file-loading">正在读取文件…</div></main><footer class="git-file-footer"><span id="git-file-footnote">只读预览</span><span>Esc 关闭</span></footer></div></dialog>`)
document.body.insertAdjacentHTML('beforeend',`<dialog id="permission-dialog" class="permission-dialog"><div class="permission-shell"><div class="permission-kicker"><span class="permission-pulse"></span><span>需要你的批准</span></div><h2 id="permission-title">Agent 请求执行操作</h2><p id="permission-summary"></p><div class="permission-scope"><span id="permission-kind">操作</span><code id="permission-scope"></code></div><label class="permission-auto"><span><b>后续同类请求</b><small>只影响当前这一轮任务，结束后自动恢复询问。</small></span><select id="permission-auto-policy"><option value="ASK">每次都询问</option><option value="EDITS">自动允许文件修改</option><option value="ALL">自动允许所有请求</option></select></label><div class="permission-guide"><b>怎么选？</b><span><strong>仅这次</strong>：只执行当前请求。</span><span><strong>本轮允许</strong>：本轮同类请求不再打断。</span><span><strong>始终允许</strong>：以后也自动允许，请谨慎使用。</span></div><label class="permission-feedback"><span>拒绝原因（可选）</span><textarea id="permission-feedback" placeholder="告诉 Agent 应该如何调整"></textarea></label><div id="permission-error" class="fork-error"></div><div class="permission-actions"><button type="button" class="permission-deny" data-permission-action="deny">拒绝</button><button type="button" class="permission-secondary" data-permission-decision="ALLOW_ONCE">仅这次</button><button type="button" class="permission-secondary" data-permission-decision="ALLOW_TURN">本轮允许这个文件</button><button type="button" class="permission-secondary" data-permission-decision="ALLOW_ALL_TURN">本轮允许编辑所有文件</button><button type="button" class="permission-primary" data-permission-decision="ALLOW_ALWAYS">始终允许</button></div></div></dialog>`)
document.body.insertAdjacentHTML('beforeend',`<dialog id="review-dialog" class="permission-dialog review-dialog"><div class="permission-shell"><div class="permission-kicker"><span class="permission-pulse"></span><span>确认这一次修改</span></div><h2>先看 Diff，再决定是否写入</h2><p id="review-path"></p><pre id="review-diff" class="review-diff"></pre><button type="button" id="review-expand" class="permission-secondary hidden">查看全部</button><label class="permission-feedback"><span>拒绝原因（可选）</span><textarea id="review-feedback" placeholder="告诉 Agent 应该如何调整"></textarea></label><div id="review-error" class="fork-error"></div><div class="permission-actions"><button type="button" class="permission-deny" id="review-reject">拒绝</button><button type="button" class="permission-secondary" id="review-feedback-reject">拒绝并反馈</button><button type="button" class="permission-primary" id="review-accept">接受</button></div></div></dialog>`)
document.body.insertAdjacentHTML('beforeend',`<dialog id="plan-confirm-dialog" class="permission-dialog review-dialog"><div class="permission-shell"><div class="permission-kicker"><span class="permission-pulse"></span><span>确认计划</span></div><h2>先看计划，再决定是否执行</h2><pre id="plan-confirm-text" class="review-diff"></pre><div id="plan-confirm-rich" class="confirm-rich md hidden"></div><p class="plan-confirm-note">选确认并开始执行后，按改前询问执行：工作区内改文件直接写入，本轮结束后集中审查 Diff。选确认并本轮允许编辑后，本轮结束不强制审查 Diff。删除、联网和外部路径仍会询问。</p><div id="plan-confirm-error" class="fork-error"></div><div class="permission-actions plan-confirm-actions"><button type="button" class="permission-primary" data-plan-choice="EXECUTE_ASK">确认并开始执行</button><button type="button" class="permission-secondary" data-plan-choice="EXECUTE_EDIT_TURN">确认并本轮允许编辑</button><button type="button" class="permission-secondary" data-plan-choice="REVISE">继续修改计划</button><button type="button" class="permission-deny" data-plan-choice="STOP">先停在这里</button></div></div></dialog><dialog id="delivery-confirm-dialog" class="permission-dialog review-dialog"><div class="permission-shell"><div class="permission-kicker"><span class="permission-pulse"></span><span>确认交付</span></div><h2 id="delivery-confirm-title">确认当前阶段</h2><pre id="delivery-confirm-text" class="review-diff"></pre><section id="delivery-confirm-doc" class="confirm-doc hidden"><div class="confirm-doc-path"><span>文档</span><code id="delivery-confirm-doc-path"></code></div><div id="delivery-confirm-doc-body" class="confirm-rich md hidden"></div><div id="delivery-confirm-doc-error" class="confirm-doc-error hidden" role="alert"></div></section><div id="delivery-confirm-error" class="fork-error"></div><div class="permission-actions" id="delivery-confirm-actions"></div></div></dialog>`)
document.body.insertAdjacentHTML('beforeend',`<dialog id="secret-read-dialog" class="permission-dialog review-dialog"><div class="permission-shell"><div class="permission-kicker"><span class="permission-pulse"></span><span>本次读取配置文件</span></div><h2>未发现认证字段，是否允许这一次读取？</h2><p id="secret-read-path"></p><p class="plan-confirm-note">允许后，内容将进入对话。这一次授权在读取完成后立即失效。</p><div id="secret-read-error" class="fork-error"></div><div class="permission-actions plan-confirm-actions"><button type="button" class="permission-primary" data-secret-read="allow">允许本次读取</button><button type="button" class="permission-deny" data-secret-read="deny">拒绝</button></div></div></dialog>`)
document.body.insertAdjacentHTML('beforeend',`<dialog id="command-approval-dialog" class="permission-dialog review-dialog"><div class="permission-shell"><div class="permission-kicker"><span class="permission-pulse"></span><span>确认命令</span></div><h2>一次确认命令、网络和外部路径</h2><pre id="command-approval-text" class="review-diff"></pre><div id="command-approval-hosts"></div><p class="plan-confirm-note">允许主机后，本会话会记住这些主机，但不会按数据包过滤主机名。可以只勾选其中一部分主机；未勾选的主机不会放开，命令要等列出的主机都允许后才会执行。</p><div id="command-approval-error" class="fork-error"></div><div class="permission-actions plan-confirm-actions"><button type="button" class="permission-primary" data-command-approval="allow">允许本次请求</button><button type="button" class="permission-secondary" data-command-approval="turn">本轮允许这条命令</button><button type="button" class="permission-secondary" data-command-approval="always">始终允许这条命令</button><button type="button" class="permission-deny" data-command-approval="deny">拒绝</button></div></div></dialog>`)
document.body.insertAdjacentHTML('beforeend',`<dialog id="user-question-dialog" class="permission-dialog user-question-dialog"><form method="dialog" class="permission-shell" id="user-question-form"><div class="permission-kicker"><span class="permission-pulse"></span><span>Agent 需要你的回答</span></div><h2>请回答下面的问题</h2><p id="user-question-text"></p><textarea id="user-question-answer" required placeholder="输入你的回答…"></textarea><div id="user-question-error" class="fork-error"></div><div class="permission-actions"><button type="button" class="permission-secondary" id="user-question-cancel">稍后回答</button><button type="submit" class="permission-primary">提交回答</button></div></form></dialog>`)
const sessionTitleElement=$('#session-title'), titleLine=document.createElement('div');titleLine.className='title-line';sessionTitleElement.parentNode.insertBefore(titleLine,sessionTitleElement);titleLine.appendChild(sessionTitleElement);titleLine.insertAdjacentHTML('beforeend',`<button id="rename-session" class="rename-session" title="修改会话标题" aria-label="修改会话标题">✎</button><button id="delete-session" class="rename-session delete-session" title="删除会话" aria-label="删除会话">${iconSvg('trash')}</button><input id="rename-input" class="rename-input hidden" maxlength="80" aria-label="会话标题">`)
const sidebar=$('.sidebar'),workspaceBox=$('#workspace'),workspaceTitle=workspaceBox.previousElementSibling,metricsBox=$('#metrics'),metricsTitle=metricsBox.previousElementSibling,mapTitle=document.querySelector('.map-title'),newSessionButton=$('#new-session');workspaceTitle.remove();workspaceBox.remove();metricsTitle.remove();metricsBox.remove();mapTitle.textContent='会话';mapTitle.classList.remove('map-title');newSessionButton.className='left-new-session';newSessionButton.innerHTML=`${iconSvg('message-plus')}<span>新建对话</span>`;const sidebarActions=document.createElement('div');sidebarActions.className='sidebar-actions';sidebar.insertBefore(sidebarActions,mapTitle);sidebarActions.appendChild(newSessionButton);sidebarActions.insertAdjacentHTML('beforeend',`<button id="toggle-left" class="side-collapse" title="收起左栏" aria-label="收起左栏">${iconSvg('panel-left')}</button>`)
async function api(path,options={}){const r=await fetch(path,{headers:{'content-type':'application/json',...(options.headers||{})},...options});const b=await r.json();if(!r.ok)throw Error(b.error||'请求失败');return b}
const shell=$('.shell')
let leftCollapsed=false,rightCollapsed=false
try{leftCollapsed=localStorage.getItem('agentcode.leftCollapsed')==='1';rightCollapsed=localStorage.getItem('agentcode.rightCollapsed')==='1'}catch{}
function applyShellState(){shell.classList.toggle('left-collapsed',leftCollapsed);shell.classList.toggle('right-collapsed',rightCollapsed);$('#toggle-left').title=leftCollapsed?'展开左栏':'收起左栏';$('#toggle-right').title=rightCollapsed?'展开右栏':'收起右栏'}
function saveShellState(){try{localStorage.setItem('agentcode.leftCollapsed',leftCollapsed?'1':'0');localStorage.setItem('agentcode.rightCollapsed',rightCollapsed?'1':'0')}catch{}}
function setRailView(view){state.railView=view;rightCollapsed=false;document.querySelectorAll('.rail-tab').forEach(button=>button.classList.toggle('active',button.dataset.railView===view));document.querySelectorAll('.rail-view').forEach(panel=>panel.classList.toggle('hidden',panel.id!==`rail-${view}`));applyShellState();saveShellState();if(view==='files')loadFiles();if(view==='worktrees'){loadWorktreeGraph();loadGitStatus()}if(view==='config'||view==='key')loadSettings()}
async function loadWorktreeGraph(){worktreeGraphState='loading';if(state.railView==='worktrees')renderWorktrees();try{state.worktreeGraph=await api('/api/worktrees/graph');worktreeGraphState='ready';if(state.railView==='worktrees')renderWorktrees()}catch(error){state.worktreeGraph=null;worktreeGraphState='error';if(state.railView==='worktrees')renderWorktrees()}}
const effortHints={default:'不发送强度设置，由模型自行决定。',low:'每次请求都使用低强度，通常更快。',medium:'每次请求都使用中等强度。',high:'每次请求都使用高强度，通常更慢。',auto:'寒暄、评估和阅读类提问用低强度，其余情况跟随模型。'}
function updateEffortHint(){$('#config-effort-hint').textContent=effortHints[$('#config-effort').value]||''}
function applyEffortSettings(settings){
  const effort=String(settings.reasoningEffort||'default').toLowerCase(),explore=$('#config-explore-model')
  $('#config-effort').value=effortHints[effort]?effort:'default';updateEffortHint()
  configUi.loaded=true;configUi.exploreModelLocked=!!settings.exploreModelLocked;configUi.effort=$('#config-effort').value;configUi.exploreModel=(settings.exploreModel||'').trim()
  explore.value=configUi.exploreModel;explore.readOnly=configUi.exploreModelLocked
  explore.placeholder=configUi.exploreModelLocked?'已在配置文件中设置':'留空则使用会话模型'
  $('#config-explore-hint').textContent=configUi.exploreModelLocked?'配置文件里为探索单独设置了地址、协议或密钥，请到配置文件中修改。':'只读探索使用的模型，地址、协议和密钥沿用当前配置。清空后恢复使用会话模型。'
}
// 只提交改动过的项，避免把未设置的档位固定写进用户配置。
function changedEffortSettings(){if(!configUi.loaded)return {};const changed={},effort=$('#config-effort').value,exploreModel=$('#config-explore-model').value.trim();if(effort!==configUi.effort)changed.reasoningEffort=effort;if(!configUi.exploreModelLocked&&exploreModel!==configUi.exploreModel)changed.exploreModel=exploreModel;return changed}
async function loadSettings(){try{const settings=await api('/api/settings');applyEffortSettings(settings);$('#config-protocol').value=settings.protocol||'anthropic';$('#config-model').value=settings.model||'';$('#config-base-url').value=settings.baseUrl||'';$('#config-context').value=settings.contextWindow||'';$('#config-output').value=settings.maxOutputTokens||'';$('#config-strip-thinking').checked=!!settings.stripThinking;$('#config-openai-images').checked=!!settings.openaiSupportsImages;$('#key-hint').textContent=settings.authConfigured?`当前 ${settings.authHint}`:'尚未配置'}catch(error){$('#config-status').textContent=error.message;$('#key-status').textContent=error.message}}
async function saveConfig(event){event.preventDefault();const status=$('#config-status');status.textContent='保存中…';try{const effortChanges=changedEffortSettings();const saved=await api('/api/settings',{method:'POST',body:JSON.stringify({protocol:$('#config-protocol').value,model:$('#config-model').value.trim(),baseUrl:$('#config-base-url').value.trim(),contextWindow:Number($('#config-context').value),maxOutputTokens:Number($('#config-output').value),stripThinking:$('#config-strip-thinking').checked,openaiSupportsImages:$('#config-openai-images').checked,...effortChanges})});if(saved&&'reasoningEffort' in saved)applyEffortSettings(saved);else Object.assign(configUi,effortChanges.reasoningEffort?{effort:effortChanges.reasoningEffort}:{},'exploreModel' in effortChanges?{exploreModel:effortChanges.exploreModel}:{});status.textContent='配置已保存，下一轮立即使用';await refresh()}catch(error){status.textContent=error.message}}
async function saveKey(clear=false){const status=$('#key-status'),value=$('#key-value').value.trim();if(!clear&&!value){status.textContent='请输入新的 Key';return}status.textContent='保存中…';try{const settings=await api('/api/settings',{method:'POST',body:JSON.stringify(clear?{clearAuthToken:true}:{authToken:value})});$('#key-value').value='';$('#key-hint').textContent=settings.authConfigured?`当前 ${settings.authHint}`:'尚未配置';status.textContent=clear?'Key 已清除':'Key 已切换，下一轮立即使用'}catch(error){status.textContent=error.message}}
async function loadFiles(){const list=$('#rail-files-list'),preview=$('#file-preview');preview.classList.add('hidden');if(!state.active){list.innerHTML='<div class="rail-empty">选择会话后查看文件</div>';return}list.innerHTML='<div class="rail-empty">正在读取…</div>';try{const files=await api(`/api/sessions/${state.active}/files`);list.innerHTML=files.length?files.map(file=>`<button class="file-row" data-file-path="${esc(file.path)}"><span>${iconSvg('file')}</span><span class="file-copy"><b title="${esc(file.path)}">${esc(file.path.split('/').pop())}</b><small>${esc(file.operation)}${file.exists?` · ${formatBytes(file.size)}`:' · 文件不存在'}</small></span></button>`).join(''):'<div class="rail-empty">本轮尚未修改或生成文件</div>';document.querySelectorAll('.file-row').forEach(row=>row.onclick=()=>previewFile(row.dataset.filePath))}catch(error){list.innerHTML=`<div class="rail-empty rail-error">${esc(error.message)}</div>`}}
function previewFile(path,line=0){gitUi.previewKind='git';gitUi.previewSession=state.active;gitUi.previewPath=path;gitUi.previewDisplayPath=null;gitUi.previewProtected=false;gitUi.previewLine=Number.isInteger(line)&&line>0?line:0;gitUi.previewStaged=false;gitUi.previewCanDiff=true;gitUi.previewMode='file';gitUi.previewContent='';resetPreviewTabs();const dialog=$('#git-file-dialog');if(!dialog.open)dialog.showModal();loadGitPreview('file')}
function openFileRef(link){const path=link.dataset.path;if(!path||!state.active)return;previewFile(path,Number(link.dataset.line||0))}
document.addEventListener('click',event=>{const link=event.target.closest?.('a.file-ref[data-path]');if(!link)return;event.preventDefault();openFileRef(link)})
document.addEventListener('keydown',event=>{if(event.key!=='Enter'&&event.key!==' ')return;const link=event.target.closest?.('a.file-ref[data-path]');if(!link)return;event.preventDefault();openFileRef(link)})
function resetPreviewTabs(){document.querySelector('[data-git-preview="diff"]').textContent='Diff';document.querySelector('[data-git-preview="file"]').textContent='完整文件'}
function openMemoryPreview(item,type){gitUi.previewKind='memory';gitUi.previewRequest++;gitUi.previewLoading=false;gitUi.previewError=false;gitUi.previewLine=0;gitUi.previewDisplayPath=null;const reflection=type==='bullet'?(gitUi.memoryItems.find(x=>x.memoryType==='reflection'&&x.pairedBullet?.id===item.id)||item):item,paired=reflection.pairedBullet||null,selected=type==='bullet'&&paired?paired:reflection;gitUi.memoryItems=[{...reflection,memoryType:'reflection'},...(paired?[{...paired,memoryType:'bullet'}]:[])];gitUi.previewPath=selected.title||'未命名';gitUi.previewContent=selected.content||'';gitUi.previewRenderedHtml=selected.renderedHtml||'';gitUi.previewCanDiff=false;gitUi.previewMode=type;const diff=document.querySelector('[data-git-preview="diff"]'),file=document.querySelector('[data-git-preview="file"]');diff.textContent='反思';file.textContent='Bullet';diff.disabled=!paired;file.disabled=!paired;diff.classList.toggle('active',type==='reflection');file.classList.toggle('active',type==='bullet');const dialog=$('#git-file-dialog');if(!dialog.open)dialog.showModal();renderGitFileDialog()}
function formatBytes(size){if(size<1024)return `${size} B`;if(size<1024*1024)return `${(size/1024).toFixed(1)} KB`;return `${(size/1024/1024).toFixed(1)} MB`}
applyShellState()
function esc(v){return String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]))}
const branchPalette=['#f26b38','#df3e7b','#0f9f9a','#2f9d61','#c98913','#d84d58','#0891b2','#64748b']
const branchColors=new Map()
function assignBranchColors(branches=[]){const names=[...new Set(branches.map(String))].sort((a,b)=>a.localeCompare(b));branchColors.clear();let next=0;for(const name of names){const clean=name.replace(/^refs\/heads\//,'');if(clean==='main'||clean==='master')branchColors.set(name,'#2878d0');else if(clean==='develop'||clean.endsWith('/develop'))branchColors.set(name,'#8b5cf6');else{branchColors.set(name,branchPalette[next%branchPalette.length]);next++}}}
function branchColor(branch){const name=String(branch||'main').replace(/^refs\/heads\//,'');if(name==='main'||name==='master')return '#2878d0';if(name==='develop'||name.endsWith('/develop'))return '#8b5cf6';if(!branchColors.has(name)){const used=new Set(branchColors.values());let color=branchPalette.find(item=>!used.has(item))||branchPalette[branchColors.size%branchPalette.length];branchColors.set(name,color)}return branchColors.get(name)||branchPalette[0]}
function sessionTitle(id){return state.sessions.find(x=>x.id===id)?.title||'原会话'}
function sessionChildren(id){return state.sessions.filter(x=>x.parentSessionId===id)}
function ensureActivePathExpanded(){let current=state.sessions.find(x=>x.id===state.active),guard=0;while(current?.parentSessionId&&guard++<64){state.expandedSessions.add(current.parentSessionId);current=state.sessions.find(x=>x.id===current.parentSessionId)}}
function sessionTreeHtml(){
  const roots=state.sessions.filter(x=>!x.parentSessionId||!state.sessions.some(parent=>parent.id===x.parentSessionId))
  const renderNode=(session,depth,seen)=>{if(seen.has(session.id))return '';const nextSeen=new Set(seen);nextSeen.add(session.id);const children=sessionChildren(session.id),expanded=state.expandedSessions.has(session.id),hasChildren=children.length>0;return `<div class="session-tree-node"><div class="session-tree-row ${session.id===state.active?'active':''}" data-id="${esc(session.id)}" style="--tree-depth:${depth}"><button class="tree-toggle ${hasChildren?'':'empty'}" data-tree-id="${esc(session.id)}" aria-label="${expanded?'收起':'展开'}分支">${hasChildren?(expanded?'▾':'▸'):'•'}</button><span class="tree-folder ${hasChildren?'has-children':'leaf'} ${expanded?'open':''}" aria-hidden="true">${iconSvg(hasChildren?'folder':'file')}</span><span class="tree-copy"><b>${esc(session.title||'未命名会话')}</b><small>${session.messageCount} 条消息${hasChildren?` · ${children.length} 个分支`:''}</small></span></div>${hasChildren&&expanded?`<div class="session-tree-children">${children.map(child=>renderNode(child,depth+1,nextSeen)).join('')}</div>`:''}</div>`}
  return roots.map(root=>renderNode(root,0,new Set())).join('')||'<div class="muted" style="padding:10px">点击右上角创建会话</div>'
}
function sessionDepth(session,seen=new Set()){
  if(!session?.parentSessionId||seen.has(session.id))return 0
  seen.add(session.id)
  return 1+sessionDepth(state.sessions.find(x=>x.id===session.parentSessionId),seen)
}
function selectedFamily(){
  let root=state.sessions.find(x=>x.id===state.active)
  if(!root)return []
  const seen=new Set()
  while(root.parentSessionId&&!seen.has(root.id)){
    seen.add(root.id)
    const parent=state.sessions.find(x=>x.id===root.parentSessionId)
    if(!parent)break
    root=parent
  }
  const family=[],queue=[root],included=new Set()
  while(queue.length){const current=queue.shift();if(!current||included.has(current.id))continue;included.add(current.id);family.push(current);queue.push(...sessionChildren(current.id))}
  return family
}
function mapHtml(){
  const family=selectedFamily()
  if(!family.length)return '<div class="empty">选择会话后，这里会显示它的分支地图</div>'
  const lanes=new Map()
  family.forEach(session=>{const depth=sessionDepth(session);if(!lanes.has(depth))lanes.set(depth,[]);lanes.get(depth).push(session)})
  const pathFor=session=>{const path=[],seen=new Set();let current=session;while(current&&!seen.has(current.id)){seen.add(current.id);path.unshift(current.title||'未命名会话');current=state.sessions.find(x=>x.id===current.parentSessionId)}return path.join(' / ')}
  return `<svg id="map-links" class="map-links" aria-hidden="true"></svg>${[...lanes.entries()].sort((a,b)=>a[0]-b[0]).map(([depth,sessions])=>`<div class="map-lane"><div class="map-lane-label">${depth===0?'主会话':`分支层级 ${depth}`}</div>${sessions.map(x=>`<div class="map-node ${x.id===state.active?'active':''}" data-map-id="${esc(x.id)}"><b>${esc(x.title||'未命名会话')}</b><small class="map-path" title="${esc(pathFor(x))}">${esc(pathFor(x))}</small><span>${x.messageCount} 条消息</span><div class="map-badges">${x.worktreePath?`<i class="worktree-badge ${x.worktreeAvailable?'':'missing'}" style="--branch-color:${branchColor(x.gitBranch)}">${iconSvg('git-branch')}${esc(x.gitBranch||'Worktree')}</i>`:''}</div><div class="map-actions"><button class="map-fork" data-fork-id="${esc(x.id)}">＋ 创建分支</button><button class="map-delete" data-delete-id="${esc(x.id)}">删除</button></div></div>`).join('')}</div>`).join('')}`
}
function drawMapLinks(){
  const canvas=$('#map-canvas'),svg=$('#map-links');if(!canvas||!svg||$('#map-view').classList.contains('hidden'))return
  const canvasRect=canvas.getBoundingClientRect();svg.setAttribute('width',canvas.scrollWidth);svg.setAttribute('height',canvas.scrollHeight)
  svg.innerHTML=selectedFamily().filter(x=>x.parentSessionId).map(child=>{const from=canvas.querySelector(`[data-map-id="${CSS.escape(child.parentSessionId)}"]`),to=canvas.querySelector(`[data-map-id="${CSS.escape(child.id)}"]`);if(!from||!to)return '';const a=from.getBoundingClientRect(),b=to.getBoundingClientRect(),x1=a.right-canvasRect.left+canvas.scrollLeft,y1=a.top+a.height/2-canvasRect.top+canvas.scrollTop,x2=b.left-canvasRect.left+canvas.scrollLeft,y2=b.top+b.height/2-canvasRect.top+canvas.scrollTop,curve=Math.max(34,(x2-x1)*.48);return `<path d="M ${x1} ${y1} C ${x1+curve} ${y1}, ${x2-curve} ${y2}, ${x2} ${y2}"/>`}).join('')
}
function queueMapLinks(){requestAnimationFrame(()=>requestAnimationFrame(drawMapLinks))}
async function refreshMcpStatus(){if(!state.active){state.mcpStatus=null;return}try{state.mcpStatus=await api('/api/sessions/'+state.active+'/mcp')}catch(e){state.mcpStatus={servers:[],errors:[String(e.message||e)]}}}
function renderMcpStatus(){const box=$('#rail-mcp');if(!box)return;if(!state.active){box.textContent='选择会话后显示';return}const status=state.mcpStatus;if(!status){box.textContent='正在读取 MCP 状态…';return}const servers=status.servers||[],errors=status.errors||[];if(!servers.length&&!errors.length){box.textContent='未配置';return}box.innerHTML=[...servers.map(item=>`<div><b>${esc(item.name)}</b> <span>${esc(item.source||'')}</span> ${item.ok?'可用':'失败'}${item.error?` · ${esc(item.error)}`:''}</div>`),...errors.map(item=>`<div>错误：${esc(item)}</div>`)].join('')}
function render(){
  renderMcpStatus()
  $('#session-map').innerHTML=sessionTreeHtml()
  document.querySelectorAll('.session-tree-row').forEach(row=>row.onclick=e=>{if(e.target.closest('.tree-toggle'))return;const hasChildren=sessionChildren(row.dataset.id).length>0;if(hasChildren)state.expandedSessions.add(row.dataset.id);selectSession(row.dataset.id)})
  document.querySelectorAll('.tree-toggle:not(.empty)').forEach(btn=>btn.onclick=e=>{e.stopPropagation();state.expandedSessions.has(btn.dataset.treeId)?state.expandedSessions.delete(btn.dataset.treeId):state.expandedSessions.add(btn.dataset.treeId);render()})
  const m=state.metrics||{}
  const s=state.sessions.find(x=>x.id===state.active)
  $('#session-title').textContent=s?(s.title||'未命名会话'):'选择一个会话'
  renderModeSelector(s)
  const workspacePath=state.workspace||'',workspaceName=workspacePath?workspacePath.replace(/[\\/]+$/,'').split(/[\\/]/).filter(Boolean).pop()||workspacePath:'选择工作区';$('#workspace-name').textContent=workspaceName;$('#workspace-switch').title=workspacePath?`当前工作区：${workspacePath}\n点击切换工作区`:'点击选择工作区'
  $('#rename-session').disabled=!s
  $('#delete-session').disabled=!s
  const waitingApproval=(state.pendingApprovals||[]).some(item=>item.sessionId===state.active),waitingReview=(state.pendingReviews||[]).some(item=>item.sessionId===state.active),waitingPlan=(state.pendingPlanConfirm||[]).some(item=>item.sessionId===state.active),waitingDelivery=(state.pendingDeliveryConfirm||[]).some(item=>item.sessionId===state.active),waitingSecret=(state.pendingSecretReads||[]).some(item=>item.sessionId===state.active),waitingCommand=(state.pendingCommandApproval||[]).some(item=>item.sessionId===state.active),running=!!s?.running
  const idleNotice=s?.strategyIdleNotice||'',turnNotice=s?.strategyTurnNotice||'';$('#session-meta').textContent=waitingApproval?'等待权限审批…':waitingReview?'等待确认 Diff…':waitingPlan?'等待确认计划…':waitingDelivery?'等待确认交付…':waitingSecret?'等待确认本次读取…':waitingCommand?'等待确认命令…':running?(turnNotice||'Agent 正在工作…'):idleNotice;$('#session-meta').classList.toggle('hidden',!running&&!waitingApproval&&!waitingReview&&!waitingPlan&&!waitingDelivery&&!waitingSecret&&!waitingCommand&&!idleNotice)
  $('#connection').textContent=waitingApproval?'等待审批':waitingReview?'等待确认 Diff':waitingPlan?'等待确认计划':waitingDelivery?'等待确认交付':waitingSecret?'等待确认本次读取':waitingCommand?'等待确认命令':running?'Agent 工作中':'实时连接';$('#connection').classList.toggle('busy',running||waitingApproval||waitingReview||waitingPlan||waitingDelivery||waitingSecret||waitingCommand)
  const prompt=$('#prompt'),send=$('.send');prompt.disabled=!s||running;prompt.placeholder=running?'Agent 正在执行当前任务…':'描述你想完成的事情…（Enter 发送，Shift+Enter 换行）';send.disabled=!s;send.type=running?'button':'submit';send.classList.toggle('stop',running);send.innerHTML=running?iconSvg('square'):iconSvg('arrow-up');send.title=running?'停止当前任务':'发送消息';send.setAttribute('aria-label',running?'停止当前任务':'发送消息');$('#composer').classList.toggle('running',running)
  const used=Number(state.evaluation?.metrics?.contextTokens||s?.contextTokens||0),limit=state.contextWindow||0,percent=limit?Math.min(100,Math.round(used/limit*100)):0
  $('#rail-token').querySelector('.token-numbers').innerHTML=`<b>${used.toLocaleString()}</b><span>/ ${limit.toLocaleString()} tokens</span>`
  $('#token-fill').style.width=`${percent}%`;$('#token-fill').classList.toggle('warning',percent>=70);$('#token-fill').classList.toggle('danger',percent>=90)
  $('#token-caption').textContent=s?(used?`已使用 ${percent}% · 剩余约 ${Math.max(0,limit-used).toLocaleString()}`:'本轮尚未产生 Token 统计'):'选择会话后显示实时用量'
  $('#rail-eval').innerHTML=s?`${s.running?'Agent 正在运行':'Agent 已就绪'}<br>工具 ${s.toolCalls||0} 次 · 压缩 ${s.compactions||0} 次${(s.strategyIdleNotice||s.strategyTurnNotice)?`<br>${esc(s.strategyIdleNotice||s.strategyTurnNotice)}`:''}`:'选择会话后显示运行状态'
  renderTodos()
  if(state.railView==='worktrees')renderWorktrees()
  renderTranscript(s)
  $('#timeline').innerHTML=state.events.slice().reverse().map(e=>`<div class="event"><div class="event-type">${esc(e.type)} <span class="muted">· ${new Date(e.time).toLocaleTimeString()}</span></div><pre>${esc(JSON.stringify(e.payload,null,2))}</pre></div>`).join('')||'<div class="empty">本轮还没有事件</div>'
  $('#map-canvas').innerHTML=mapHtml()
  document.querySelectorAll('.map-node').forEach(x=>x.onclick=e=>{if(!e.target.closest('.map-actions'))selectSession(x.dataset.mapId)})
  document.querySelectorAll('.map-fork').forEach(x=>x.onclick=e=>{e.stopPropagation();openForkDialog(x.dataset.forkId)})
  document.querySelectorAll('.map-delete').forEach(x=>x.onclick=e=>{e.stopPropagation();openDeleteDialog(x.dataset.deleteId)})
  queueMapLinks()
  renderBoard()
  renderPermissionApproval();renderFileReview();renderPlanConfirm();renderDeliveryConfirm();renderSecretRead();renderCommandApproval();renderUserQuestion()
}
function openForkDialog(parentId){
  const parent=state.sessions.find(session=>session.id===parentId),dialog=$('#fork-dialog')
  $('#fork-parent').value=parentId;$('#fork-heading').textContent=`从「${parent?.title||'当前会话'}」创建分支`;$('#fork-error').textContent=''
  $('#fork-title').value=`${parent?.title||'会话'} · 分支`;$('#fork-branch').value=''
  const isolated=dialog.querySelector('input[value="isolated"]');isolated.disabled=!state.gitAvailable
  dialog.querySelector(`input[value="${state.gitAvailable?'isolated':'shared'}"]`).checked=true
  const warning=$('#fork-warning')
  if(!state.gitAvailable){warning.textContent='当前目录不是 Git 仓库，只能创建共享工作区的会话分支。';warning.classList.remove('hidden')}
  else if(state.rootChangedFiles>0&&!parent?.worktreePath){warning.textContent=`主工作区有 ${state.rootChangedFiles} 个未提交修改。新 Worktree 基于当前 HEAD，不会自动复制这些修改。`;warning.classList.remove('hidden')}
  else warning.classList.add('hidden')
  updateForkMode()
  dialog.showModal()
}
function updateForkMode(){const isolated=$('#fork-dialog').querySelector('input[name="fork-mode"]:checked')?.value==='isolated';$('#fork-branch').disabled=!isolated;$('#fork-branch').closest('label').classList.toggle('disabled',!isolated)}
async function submitFork(event){
  event.preventDefault();const dialog=$('#fork-dialog'),submit=$('#fork-submit'),parentId=$('#fork-parent').value,isolated=dialog.querySelector('input[name="fork-mode"]:checked')?.value==='isolated'
  submit.disabled=true;submit.textContent=isolated?'正在创建 Worktree…':'正在创建分支…';$('#fork-error').textContent=''
  try{const body=await api(`/api/sessions/${parentId}/fork`,{method:'POST',body:JSON.stringify({isolated,title:$('#fork-title').value.trim(),branchName:$('#fork-branch').value.trim()})});state.active=body.active||state.active;dialog.close();ensureActivePathExpanded();await refresh();if(isolated)setRailView('worktrees')}
  catch(error){$('#fork-error').textContent=error.message}
  finally{submit.disabled=false;submit.textContent='创建分支'}
}
function graphCommitsFor(worktree){const graph=state.worktreeGraph,nodes=new Map((graph?.nodes||[]).map(node=>[node.hash,node])),head=graph?.branches?.[worktree.branch]||worktree.head,commits=[],seen=new Set(),walk=head;while(walk&&nodes.has(walk)&&!seen.has(walk)&&commits.length<12){const node=nodes.get(walk);seen.add(walk);commits.push(node);walk=(node.parents||[])[0]}return commits.length?commits:(worktree.recentCommits||[]).slice(0,12)}
function renderVerticalWorktreeGraph(){
  const graph=state.worktreeGraph||{},nodes=graph.nodes||[],branches=Object.entries(graph.branches||{}).sort(([a],[b])=>{const rank=name=>name==='main'||name==='master'?0:name==='develop'||name.endsWith('/develop')?1:2;return rank(a)-rank(b)||a.localeCompare(b)});
  assignBranchColors(branches.map(([branch])=>branch));
  const visible=nodes.slice(0,100),index=new Map(visible.map((node,i)=>[node.hash,i])),laneByHash=new Map(),laneExpect=[],freeLanes=[];
  visible.forEach(node=>{let lane=laneByHash.get(node.hash);if(lane===undefined){lane=laneExpect.indexOf(node.hash);if(lane<0)lane=freeLanes.shift()??laneExpect.length;}
    laneByHash.set(node.hash,lane);const parents=node.parents||[];laneExpect[lane]=parents[0]||null;
    for(let i=1;i<parents.length;i++){const parent=parents[i],existing=laneExpect.indexOf(parent);if(existing<0){const extra=freeLanes.shift()??laneExpect.length;laneExpect[extra]=parent;}}
    for(let i=0;i<laneExpect.length;i++)if(laneExpect[i]===node.hash&&i!==lane){laneExpect[i]=null;freeLanes.push(i)}
  });
  const laneCount=Math.max(1,laneExpect.length,branches.length),laneGap=21,width=Math.max(240,72+laneCount*laneGap),height=Math.max(160,visible.length*34+35),x=lane=>24+lane*laneGap,y=i=>22+i*34,laneBranches=branches.map(([branch])=>branch),selectedLane=laneBranches.indexOf(selectedGraphBranch);
  const pushed=new Set(),remoteHeads=Object.values(graph.remoteBranches||{});const nodeByHash=new Map(nodes.map(node=>[node.hash,node]));const visit=(hash)=>{if(!hash||pushed.has(hash)||!nodeByHash.has(hash))return;pushed.add(hash);(nodeByHash.get(hash).parents||[]).forEach(visit)};remoteHeads.forEach(visit);
  const edgeSvg=(graph.edges||[]).filter(edge=>index.has(edge.child)&&index.has(edge.parent)).map(edge=>{const from=index.get(edge.child),to=index.get(edge.parent),a=laneByHash.get(edge.child)||0,b=laneByHash.get(edge.parent)||a,mid=x(a)+(x(b)-x(a))/2;return `<path class="graph-edge ${a===b?'straight':'merge'}" style="--graph-color:${branchColor(laneBranches?.[a]||'main')}" d="M ${x(a)} ${y(from)} L ${mid} ${y(from)} L ${mid} ${y(to)} L ${x(b)} ${y(to)}"/>`}).join('');
  const nodeSvg=visible.map((node,i)=>{const lane=laneByHash.get(node.hash)||0,branch=laneBranches[lane],color=branchColor(branch),active=selectedLane<0||lane===selectedLane,remote=pushed.has(node.hash);return `<g class="graph-commit ${active?'':'dimmed'} ${remote?'pushed':'local'}" style="--graph-color:${color}" tabindex="0" role="button" aria-label="${remote?'已推送':'仅本地'}提交：${esc(node.subject||'(无提交信息)')}" data-graph-branch="${esc(branch)}" data-commit-detail="${esc(node.subject||'(无提交信息)')} · ${esc(node.author||'未知作者')} · ${esc(node.hash.slice(0,8))}"><circle cx="${x(lane)}" cy="${y(i)}" r="4"/>${remote?'':'<circle class="graph-local-marker" cx="'+x(lane)+'" cy="'+y(i)+'" r="1.7"/>'}<text x="${x(lane)+11}" y="${y(i)+4}">${esc(node.subject||'(无提交信息)')}</text></g>`}).join('');
  const laneRails=laneBranches.map((branch,lane)=>`<line class="graph-lane-rail" style="--graph-color:${branchColor(branch)}" x1="${x(lane)}" y1="8" x2="${x(lane)}" y2="${height-8}"/>`).join('');
  return `<div class="worktree-graph-shell"><div class="worktree-graph-caption"><b>Commit Graph</b><span>${selectedGraphBranch?`当前分支：${esc(selectedGraphBranch)}`:`${visible.length} 个提交 · ${branches.length} 个分支`}</span></div><div class="worktree-graph-scroll"><svg class="worktree-graph-svg" viewBox="0 0 ${width} ${height}" width="${width}" height="${height}" aria-label="竖向 Git 分支图">${laneRails}${edgeSvg}${nodeSvg}</svg></div></div>`
}
function bindGraphNodes(){document.querySelectorAll('[data-commit-detail]').forEach(button=>{button.onclick=()=>{selectedGraphBranch=button.dataset.graphBranch||selectedGraphBranch;refreshGraphOnly()};button.onkeydown=e=>{if(e.key==='Enter'||e.key===' '){e.preventDefault();button.click()}}})}
function refreshGraphOnly(){const host=$('#rail-worktree-list'),scroll=$('.worktree-graph-scroll'),top=scroll?.scrollTop||0;if(!host||!state.worktreeGraph?.nodes?.length)return;host.innerHTML=renderVerticalWorktreeGraph();bindGraphNodes();requestAnimationFrame(()=>{const next=$('.worktree-graph-scroll');if(next)next.scrollTop=top})}
function renderWorktrees(){
  const rail=$('#right-rail'),railTop=rail?.scrollTop||0,graphScroll=$('.worktree-graph-scroll'),graphTop=graphScroll?graphScroll.scrollTop:worktreeGraphScrollTop;worktreeGraphScrollTop=graphTop;const current=$('#rail-worktree-current'),list=$('#rail-worktree-list'),session=state.sessions.find(item=>item.id===state.active)
  const signature=JSON.stringify([state.active,state.worktreeGraph,state.worktrees,gitUi.status,selectedGraphBranch]);if(signature===worktreeUiSignature)return;worktreeUiSignature=signature
  if(!state.gitAvailable){current.innerHTML=`<div class="rail-card worktree-empty"><div class="worktree-status"><span class="status-dot missing"></span><b>当前工作区不是 Git 仓库</b></div><p>删除 .git 后，AgentCode 无法读取分支和提交轨迹。</p><button id="init-git-repository" class="rail-primary" ${gitUi.busy?'disabled':''}>初始化本地 Git 仓库</button></div>`;list.innerHTML='';$('#init-git-repository').onclick=initGitRepository;return}
  current.innerHTML=session?.worktreePath?`<div class="rail-card worktree-current"><div class="worktree-status"><span class="status-dot ${session.worktreeAvailable?'ok':'missing'}"></span><b>${session.worktreeAvailable?'已绑定隔离工作区':'绑定已失效'}</b></div><code>${esc(session.gitBranch||'detached')}</code><small title="${esc(session.worktreePath)}">${esc(session.worktreePath)}</small><div class="worktree-meta"><span>${session.changedFiles||0} 个修改</span><span>${esc((session.head||session.baseCommit||'').slice(0,8))}</span></div></div>`:`<div class="rail-card worktree-current shared"><div class="worktree-status"><span class="status-dot"></span><b>共享主工作区</b></div><small title="${esc(session?.executionCwd||'')}">${esc(session?.executionCwd||'选择会话后显示')}</small><p>创建会话分支时可选择独立 Worktree。</p></div>`
  list.innerHTML=state.worktreeGraph?.nodes?.length?renderVerticalWorktreeGraph():worktreeGraphState==='error'?'<div class="rail-empty rail-error">Git Commit Graph 读取失败，请点击 Worktree 图标重试</div>':worktreeGraphState==='ready'?'<div class="rail-empty git-graph-empty"><b>还没有本地提交</b><span>当前没有远端仓库或本地 commit。</span><span>请先点击“暂存全部”，再填写提交信息并提交，之后这里会显示本地分支树。</span></div>':'<div class="rail-empty">正在读取 Git Commit Graph…</div>'
  bindGraphNodes()
  renderGitManager();requestAnimationFrame(()=>{if(rail)rail.scrollTop=railTop;const next=$('.worktree-graph-scroll');if(next)next.scrollTop=worktreeGraphScrollTop})
}
async function loadGitStatus(){
  if(!state.active){gitUi.session=null;gitUi.status=null;renderGitManager();return}
  gitUi.session=state.active;gitUi.status=null;gitUi.notice='';gitUi.error=false;renderGitManager()
  try{gitUi.status=await api(`/api/sessions/${state.active}/git/status`)}catch(error){gitUi.notice=error.message;gitUi.error=true}
  renderGitManager()
}
function gitStatusLabel(file){if(file.conflict)return '冲突';if(file.untracked)return '未跟踪';const code=`${file.indexStatus||' '}${file.worktreeStatus||' '}`.trim();return code||'修改'}
function gitFileGroup(title,files,operation){
  if(!files.length)return ''
  const staged=operation==='unstage'
  return `<section class="git-file-group"><div class="git-group-head"><b>${title}</b><button class="git-batch" data-git-op="${operation}" data-git-all="true">${staged?'全部取消':'暂存全部'}</button></div>${files.map(file=>`<div class="git-file-row ${file.conflict?'conflict':''}"><button class="git-file-open" data-git-diff="${esc(file.path)}" data-git-display="${esc(file.displayPath||file.path)}" data-git-staged="${staged}" data-git-protected="${file.protected?'true':'false'}"><span class="git-state-code">${esc(gitStatusLabel(file))}</span><span title="${esc(file.displayPath||file.path)}">${esc(file.displayPath||file.path)}</span></button><button class="git-file-action" data-git-op="${operation}" data-git-path="${esc(file.path)}" title="${staged?'取消暂存':'暂存'}">${staged?'−':'＋'}</button></div>`).join('')}</section>`
}
function renderGitManager(){
  const host=$('#git-manager'),rail=$('#right-rail'),railTop=rail?.scrollTop||0;if(!host)return
  if(!state.active){host.innerHTML='<div class="rail-empty">选择会话后管理 Git 状态</div>';requestAnimationFrame(()=>{if(rail)rail.scrollTop=railTop});return}
  if(gitUi.session!==state.active||!gitUi.status){host.innerHTML=gitUi.notice?`<div class="git-notice error">${esc(gitUi.notice)}</div>`:'<div class="rail-empty">正在读取 Git 状态…</div>';requestAnimationFrame(()=>{if(rail)rail.scrollTop=railTop});return}
  const status=gitUi.status,files=status.files||[],staged=files.filter(file=>file.staged),unstaged=files.filter(file=>file.unstaged),color=branchColor(status.branch),remote=status.remote||((status.remotes||[]).includes('origin')?'origin':(status.remotes||[])[0]||''),sync=status.upstream?`${status.ahead} ↑ · ${status.behind} ↓`:'尚未关联远端',clean=!files.length
  const remoteOptions=(status.remotes||[]).map(name=>`<option value="${esc(name)}" ${name===remote?'selected':''}>${esc(name)}</option>`).join('')
  const commitEnabled=staged.length>0||unstaged.length>0,commitLabel=staged.length?'提交到本地':'暂存全部并提交';
  host.innerHTML=`<div class="git-head" style="--branch-color:${color}"><div><span class="git-branch-dot"></span><b>${esc(status.branch||'detached HEAD')}</b><small>${esc(sync)}</small></div><button id="git-refresh" class="git-icon-button" title="刷新 Git 状态">↻</button></div>${gitUi.notice?`<div class="git-notice ${gitUi.error?'error':'success'}">${esc(gitUi.notice)}</div>`:''}<div class="git-state-summary"><span>${clean?'工作区干净':`${files.length} 个变更`}</span><span>${staged.length} 已暂存</span></div>${gitFileGroup('未暂存',unstaged,'stage')}${gitFileGroup('已暂存',staged,'unstage')}${clean?'<div class="git-clean"><span>✓</span><b>没有待提交的修改</b></div>':''}<form id="git-commit-form" class="git-commit-form"><textarea id="git-commit-message" maxlength="2000" placeholder="提交信息" ${commitEnabled?'':'disabled'}></textarea><button type="submit" ${commitEnabled?'':'disabled'}>${commitLabel}</button></form><div class="git-push-row"><select id="git-remote" ${remoteOptions?'':'disabled'}>${remoteOptions||'<option>未配置远端</option>'}</select><button id="git-push" ${status.detached||(!status.upstream&&!remoteOptions)?'disabled':''}>${status.upstream?'推送':'发布分支'}</button></div><p class="git-auth-hint">推送复用系统 Git 凭据或 SSH Key，AgentCode 不保存 Git 密钥。</p>`
  $('#git-refresh').onclick=loadGitStatus
  document.querySelectorAll('[data-git-op]').forEach(button=>button.onclick=()=>gitAction(button.dataset.gitOp,{all:button.dataset.gitAll==='true',paths:button.dataset.gitPath?[button.dataset.gitPath]:[]}))
  document.querySelectorAll('[data-git-diff]').forEach(button=>button.onclick=()=>loadGitDiff(button.dataset.gitDiff,button.dataset.gitStaged==='true',button.dataset.gitProtected==='true',button.dataset.gitDisplay))
  $('#git-commit-form').onsubmit=async event=>{event.preventDefault();const message=$('#git-commit-message').value.trim();if(!message)return;if(!staged.length&&unstaged.length)await gitAction('stage',{all:true,paths:[]});if(message)gitAction('commit',{message})}
  $('#git-push').onclick=()=>gitAction('push',{remote:gitUi.status?.upstream?'':($('#git-remote').value||'')});requestAnimationFrame(()=>{if(rail)rail.scrollTop=railTop})
}
function previewLines(content,mode,target=0){
  return String(content??'').split('\n').map((line,index)=>{let kind='';if(mode==='diff'){if(line.startsWith('@@'))kind='hunk';else if(line.startsWith('+++')||line.startsWith('---')||line.startsWith('diff ')||line.startsWith('index '))kind='meta';else if(line.startsWith('+'))kind='added';else if(line.startsWith('-'))kind='removed'}else if(target===index+1)kind='target';return `<span class="git-code-line ${kind}"><i>${index+1}</i><code>${esc(line)||' '}</code></span>`}).join('')
}
function renderGitFileDialog(){
  const memory=gitUi.previewKind==='memory',fileMode=!memory&&gitUi.previewMode==='file',hasRich=fileMode&&!!gitUi.previewRenderedHtml,rich=hasRich&&gitUi.previewView==='rendered',failed=!memory&&gitUi.previewError
  $('#git-file-name').textContent=gitUi.previewDisplayPath||gitUi.previewPath||'文件';$('#git-file-context').textContent=memory?(gitUi.previewMode==='reflection'?'反思内容':'Bullet 内容'):gitUi.previewMode==='diff'?(gitUi.previewStaged?'已暂存 Diff':'工作区 Diff'):'当前文件完整内容'
  document.querySelectorAll('[data-git-preview]').forEach(button=>{const kind=button.dataset.gitPreview;if(kind==='rendered')button.classList.toggle('hidden',!hasRich);if(kind==='file'&&!memory)button.textContent=hasRich?'源码':'完整文件';if(!memory)button.classList.toggle('active',kind===(rich?'rendered':gitUi.previewMode));button.disabled=gitUi.previewKind==='git'&&kind==='diff'&&!gitUi.previewCanDiff})
  const host=$('#git-file-content'),target=fileMode&&!rich&&!failed?gitUi.previewLine:0
  host.innerHTML=gitUi.previewLoading?'<div class="git-file-loading">正在读取文件…</div>':memory?`<article class="memory-markdown md">${gitUi.previewRenderedHtml||`<p>${esc(gitUi.previewContent).replace(/\n/g,'<br>')}</p>`}</article>`:failed?`<div class="git-file-error" role="alert"><b>${esc(gitUi.previewContent)}</b><span>可以关闭窗口，或让助手重新查找这个文件。</span></div>`:rich?`<article class="memory-markdown file-markdown md">${gitUi.previewRenderedHtml}</article>`:`<div class="git-code-view ${gitUi.previewMode}">${previewLines(gitUi.previewContent,gitUi.previewMode,target)}</div>`
  window.RichContent?.enhance(host)
  let footnote=memory?'只读预览 · 来源于本地 .agentcode 文件':gitUi.previewMode==='diff'?'绿色为新增，红色为删除':rich||failed?'只读预览':'只读预览 · 行号仅用于查看'
  host.scrollTop=0;host.scrollLeft=0
  if(target&&!gitUi.previewLoading){const row=host.querySelector('.git-code-line.target');if(row){host.scrollTop=Math.max(0,row.getBoundingClientRect().top-host.getBoundingClientRect().top-(host.clientHeight-row.offsetHeight)/2);footnote=`只读预览 · 已定位到第 ${target} 行`}else footnote=`只读预览 · 文件中没有第 ${target} 行，内容可能已变化`}
  $('#git-file-footnote').textContent=footnote
}
async function loadGitPreview(mode,view){
  const request=++gitUi.previewRequest;gitUi.previewMode=mode;gitUi.previewLoading=true;gitUi.previewContent='';gitUi.previewRenderedHtml='';gitUi.previewError=false;renderGitFileDialog()
  try{let content,rendered='';if(gitUi.previewProtected){content='受保护'}else if(mode==='diff'){const body=await api(`/api/sessions/${gitUi.previewSession}/git/diff?path=${encodeURIComponent(gitUi.previewPath)}&staged=${gitUi.previewStaged}`);content=body.diff}else{const body=await api(`/api/files/content?sessionId=${encodeURIComponent(gitUi.previewSession)}&path=${encodeURIComponent(gitUi.previewPath)}`);content=body.content;rendered=body.renderedHtml||''}if(request===gitUi.previewRequest){gitUi.previewContent=content;gitUi.previewRenderedHtml=rendered;gitUi.previewView=view||(rendered&&!gitUi.previewLine?'rendered':'source')}}
  catch(error){if(request===gitUi.previewRequest){gitUi.previewContent=`无法读取：${error.message}`;gitUi.previewError=mode!=='diff'}}
  finally{if(request===gitUi.previewRequest){gitUi.previewLoading=false;renderGitFileDialog()}}
}
function loadGitDiff(path,staged,protectedFile=false,displayPath=''){gitUi.previewLine=0;gitUi.previewKind='git';gitUi.previewSession=state.active;gitUi.previewPath=path;gitUi.previewDisplayPath=displayPath||path;gitUi.previewProtected=!!protectedFile;gitUi.previewStaged=staged;gitUi.previewCanDiff=true;gitUi.previewMode='diff';gitUi.previewContent='';resetPreviewTabs();$('#git-file-dialog').showModal();loadGitPreview('diff')}
async function gitAction(operation,payload){
  if(gitUi.busy)return;gitUi.busy=true;gitUi.notice='正在处理…';gitUi.error=false;renderGitManager()
  try{gitUi.status=await api(`/api/sessions/${state.active}/git/${operation}`,{method:'POST',body:JSON.stringify(payload)});gitUi.notice=operation==='commit'?'本地提交已创建':operation==='push'?'推送完成':operation==='stage'?'已加入暂存区':'已取消暂存';await refresh();if(state.railView==='worktrees')await loadWorktreeGraph()}
  catch(error){gitUi.notice=error.message;gitUi.error=true}
  finally{gitUi.busy=false;renderGitManager()}
}
function renderModeSelector(session){
  const bar=$('#mode-bar'),select=$('#mode-select'),hint=$('#mode-hint'),sandbox=$('#sandbox-label')
  if(!bar||!select)return
  if(!session){bar.classList.add('hidden');return}
  bar.classList.remove('hidden')
  select.value=session.mode||'ASK'
  select.disabled=!!session.running
  hint.textContent=session.turns===0?'可用选择器切换计划、只读、改前询问、本轮允许编辑或全部询问。':''
  sandbox.textContent=session.sandboxLabel||'未隔离'
  const modelLabel=$('#model-label');if(modelLabel)modelLabel.textContent=(state.model?('模型 '+state.model):'')+(state.protocol?(' · 协议 '+state.protocol):'')
  const deliveryLabel=$('#delivery-label')
  if(deliveryLabel){
    if(session.deliveryActive){
      let text='交付 '+ (session.deliveryTask||'') +' / '+ (session.deliveryStage||'') +' / '+ (session.deliveryDocStatus||'')
      if(session.deliveryRole) text+=' · '+session.deliveryRole+(session.deliveryModel?(' '+session.deliveryModel):'')
      if((session.acceptanceItems||[]).length) text+=' · 验收 '+(session.acceptanceItems||[]).map(item=>item.index+'.'+(item.result||'待判定')).join(' ')
      deliveryLabel.textContent=text
    }else deliveryLabel.textContent=''
  }
}
async function switchSessionMode(){
  const session=state.sessions.find(item=>item.id===state.active),select=$('#mode-select')
  if(!session||!select||session.running)return
  try{await api(`/api/sessions/${session.id}/mode`,{method:'POST',body:JSON.stringify({mode:select.value})});await refresh()}
  catch(error){select.value=session.mode||'ASK';showRailStatus(error.message,true)}
}
function renderPermissionApproval(){
  const approval=(state.pendingApprovals||[]).find(item=>item.sessionId===state.active),dialog=$('#permission-dialog')
  if(!approval){permissionUi.current=null;if(dialog.open)dialog.close();return}
  if(permissionUi.current===approval.id&&dialog.open)return
  permissionUi.current=approval.id;permissionUi.busy=false;$('#permission-title').textContent=approval.kind==='edit'?'允许修改文件？':'允许执行命令？';$('#permission-summary').textContent=approval.summary||'Agent 请求执行受保护操作';$('#permission-kind').textContent=approval.kind==='edit'?'文件修改':'命令';$('#permission-scope').textContent=approval.scope||'';$('#permission-feedback').value='';$('#permission-auto-policy').value='ASK';$('#permission-error').textContent=''
  document.querySelectorAll('[data-permission-decision]').forEach(button=>button.classList.toggle('hidden',!(approval.choices||[]).includes(button.dataset.permissionDecision)))
  if(!dialog.open)dialog.showModal()
}
function reviewPreview(diff,expanded){const lines=String(diff||'').split('\n');if(expanded||lines.length<=200)return String(diff||'');return lines.slice(0,200).join('\n')+'\n[仅展示前 200 行，确认针对整次修改]'}
function renderFileReview(){
  const review=(state.pendingReviews||[]).find(item=>item.sessionId===state.active),dialog=$('#review-dialog')
  if(!review){reviewUi.current=null;reviewUi.expanded=false;if(dialog.open)dialog.close();return}
  if(reviewUi.current===review.id&&dialog.open)return
  reviewUi.current=review.id;reviewUi.busy=false;reviewUi.expanded=false;$('#review-path').textContent=(review.verb||'修改')+' · '+(review.path||'');$('#review-diff').textContent=reviewPreview(review.diff,false);$('#review-expand').classList.toggle('hidden',String(review.diff||'').split('\n').length<=200);$('#review-feedback').value='';$('#review-error').textContent=''
  if(!dialog.open)dialog.showModal()
}
function renderPlanConfirm(){
  const confirm=(state.pendingPlanConfirm||[]).find(item=>item.sessionId===state.active),dialog=$('#plan-confirm-dialog')
  if(!confirm){planConfirmUi.current=null;if(dialog.open)dialog.close();$('#plan-confirm-rich').replaceChildren();return}
  if(planConfirmUi.current===confirm.id&&dialog.open)return
  planConfirmUi.current=confirm.id;planConfirmUi.busy=false;const plain=$('#plan-confirm-text'),rich=$('#plan-confirm-rich'),hasRich=!!confirm.renderedHtml;plain.textContent=hasRich?'':confirm.planText||'';plain.classList.toggle('hidden',hasRich);rich.innerHTML=hasRich?confirm.renderedHtml:'';rich.classList.toggle('hidden',!hasRich);rich.scrollTop=0;dialog.classList.toggle('has-rich',hasRich);$('#plan-confirm-error').textContent=''
  if(!dialog.open)dialog.showModal()
}
function deliveryChoices(kind){
  if(kind==='path')return [['ENTER','进入交付'],['DAILY','按日常处理'],['STOP','先停在这里']]
  if(kind==='resume')return [['RESUME','继续上次交付'],['NEW_TASK','开始新任务'],['STOP','先停在这里']]
  if(kind==='baseline')return [['CONFIRM_BASELINE','确认这些文档是本次基线'],['STOP','先停在阅读']]
  if(kind==='accept')return [['CLOSE','确认完成'],['REVISE','继续处理'],['STOP','先停在这里']]
  return [['CONFIRM','确认正式稿'],['REVISE','继续修改'],['STOP','先停在这里']]
}
function renderDeliveryDocument(confirm,dialog){
  const failure=confirm.documentHtml?'':confirm.documentError||'',html=confirm.documentHtml||(!failure&&confirm.documentPath?'<p>文档内容为空。</p>':''),shown=!!(html||failure),body=$('#delivery-confirm-doc-body'),error=$('#delivery-confirm-doc-error'),path=$('#delivery-confirm-doc-path')
  $('#delivery-confirm-doc').classList.toggle('hidden',!shown);dialog.classList.toggle('has-rich',shown)
  path.textContent=confirm.documentPath||'';path.parentElement.classList.toggle('hidden',!confirm.documentPath)
  body.innerHTML=html;body.classList.toggle('hidden',!html);body.scrollTop=0
  error.textContent=failure?`无法读取文档正文：${failure}。可以先停下检查文件，或继续选择下方操作。`.replace(/[。.]+。/,'。'):'';error.classList.toggle('hidden',!failure)
}
function renderDeliveryConfirm(){
  const confirm=(state.pendingDeliveryConfirm||[]).find(item=>item.sessionId===state.active),dialog=$('#delivery-confirm-dialog')
  if(!confirm){deliveryConfirmUi.current=null;if(dialog&&dialog.open)dialog.close();$('#delivery-confirm-doc-body')?.replaceChildren();return}
  if(deliveryConfirmUi.current===confirm.id&&dialog.open)return
  deliveryConfirmUi.current=confirm.id;deliveryConfirmUi.busy=false;$('#delivery-confirm-title').textContent=confirm.title||'确认当前阶段';$('#delivery-confirm-text').textContent=confirm.body||'';renderDeliveryDocument(confirm,dialog);$('#delivery-confirm-error').textContent=''
  const actions=$('#delivery-confirm-actions');actions.innerHTML='';deliveryChoices(confirm.kind).forEach(([choice,label],index)=>{const button=document.createElement('button');button.type='button';button.className=index===0?'permission-primary':choice==='STOP'?'permission-deny':'permission-secondary';button.textContent=label;button.onclick=()=>resolveDeliveryConfirm(choice);actions.append(button)})
  if(!dialog.open)dialog.showModal()
}
function renderSecretRead(){
  const request=(state.pendingSecretReads||[]).find(item=>item.sessionId===state.active),dialog=$('#secret-read-dialog')
  if(!request){secretReadUi.current=null;if(dialog.open)dialog.close();return}
  if(secretReadUi.current===request.id&&dialog.open)return
  secretReadUi.current=request.id;secretReadUi.busy=false;$('#secret-read-path').textContent=request.path||'配置文件';$('#secret-read-error').textContent=''
  if(!dialog.open)dialog.showModal()
}
function commandApprovalSummary(request){
  const lines=[`命令：${request.commandSignature||''}`]
  if(request.needsCommandApproval)lines.push(`需要确认：${request.commandDanger||request.commandSignature||''}`)
  if(request.needsNetwork)lines.push((request.networkHosts||[]).length?`需要访问主机：${request.networkHosts.join(', ')}`:'需要网络')
  if((request.outsidePaths||[]).length)lines.push(`需要写入工作区外路径：${request.outsidePaths.join(', ')}`)
  return lines.join('\n')
}
function renderCommandApproval(){
  const request=(state.pendingCommandApproval||[]).find(item=>item.sessionId===state.active),dialog=$('#command-approval-dialog')
  if(!request){commandApprovalUi.current=null;if(dialog.open)dialog.close();return}
  if(commandApprovalUi.current===request.id&&dialog.open)return
  commandApprovalUi.current=request.id;commandApprovalUi.busy=false;$('#command-approval-text').textContent=commandApprovalSummary(request);$('#command-approval-error').textContent=''
  const hosts=$('#command-approval-hosts');hosts.innerHTML='';(request.networkHosts||[]).forEach(host=>{const label=document.createElement('label');label.style.display='block';const box=document.createElement('input');box.type='checkbox';box.checked=true;box.dataset.host=host;label.append(box,document.createTextNode(' '+host));hosts.append(label)})
  document.querySelectorAll('[data-command-approval="turn"],[data-command-approval="always"]').forEach(button=>{button.style.display=request.canRemember?'':'none'})
  if(!dialog.open)dialog.showModal()
}
async function resolveCommandApproval(action){
  const request=(state.pendingCommandApproval||[]).find(item=>item.id===commandApprovalUi.current);if(!request||commandApprovalUi.busy)return
  commandApprovalUi.busy=true;$('#command-approval-error').textContent='正在提交选择…'
  const selected=[...document.querySelectorAll('#command-approval-hosts input:checked')].map(item=>item.dataset.host)
  const remember=action==='turn'?'TURN':action==='always'?'ALWAYS':'NONE'
  const allowed=action!=='deny'
  const body=allowed?{commandAllowed:true,allowedNetworkHosts:selected,allowUnparsedNetwork:!!request.needsNetwork&&!(request.networkHosts||[]).length,allowedOutsidePaths:request.outsidePaths||[],remember}:{commandAllowed:false,allowedNetworkHosts:[],allowUnparsedNetwork:false,allowedOutsidePaths:[],remember:'NONE'}
  try{await api(`/api/command-approvals/${request.id}`,{method:'POST',body:JSON.stringify(body)});state.pendingCommandApproval=state.pendingCommandApproval.filter(item=>item.id!==request.id);commandApprovalUi.current=null;$('#command-approval-dialog').close();await refresh()}
  catch(error){$('#command-approval-error').textContent=error.message}
  finally{commandApprovalUi.busy=false}
}
async function resolveSecretRead(allowed){
  const request=(state.pendingSecretReads||[]).find(item=>item.id===secretReadUi.current);if(!request||secretReadUi.busy)return
  secretReadUi.busy=true;$('#secret-read-error').textContent='正在提交选择…'
  try{await api(`/api/secret-reads/${request.id}`,{method:'POST',body:JSON.stringify({allowed})});state.pendingSecretReads=state.pendingSecretReads.filter(item=>item.id!==request.id);secretReadUi.current=null;$('#secret-read-dialog').close();await refresh()}
  catch(error){$('#secret-read-error').textContent=error.message}
  finally{secretReadUi.busy=false}
}
async function resolveDeliveryConfirm(choice){
  const confirm=(state.pendingDeliveryConfirm||[]).find(item=>item.id===deliveryConfirmUi.current);if(!confirm||deliveryConfirmUi.busy)return
  deliveryConfirmUi.busy=true;$('#delivery-confirm-error').textContent='正在提交选择…'
  try{await api(`/api/delivery-confirms/${confirm.id}`,{method:'POST',body:JSON.stringify({choice})});state.pendingDeliveryConfirm=state.pendingDeliveryConfirm.filter(item=>item.id!==confirm.id);deliveryConfirmUi.current=null;$('#delivery-confirm-dialog').close();await refresh()}
  catch(error){$('#delivery-confirm-error').textContent=error.message}
  finally{deliveryConfirmUi.busy=false}
}
async function resolvePlanConfirm(choice){
  const confirm=(state.pendingPlanConfirm||[]).find(item=>item.id===planConfirmUi.current);if(!confirm||planConfirmUi.busy)return
  planConfirmUi.busy=true;$('#plan-confirm-error').textContent='正在提交选择…'
  try{await api(`/api/plan-confirms/${confirm.id}`,{method:'POST',body:JSON.stringify({choice})});state.pendingPlanConfirm=state.pendingPlanConfirm.filter(item=>item.id!==confirm.id);planConfirmUi.current=null;$('#plan-confirm-dialog').close();await refresh()}
  catch(error){$('#plan-confirm-error').textContent=error.message}
  finally{planConfirmUi.busy=false}
}
async function resolveFileReview(accepted,withFeedback){
  const review=(state.pendingReviews||[]).find(item=>item.id===reviewUi.current);if(!review||reviewUi.busy)return
  reviewUi.busy=true;$('#review-error').textContent='正在提交选择…'
  const feedback=withFeedback?$('#review-feedback').value.trim():''
  try{await api(`/api/reviews/${review.id}`,{method:'POST',body:JSON.stringify({accepted,feedback})});state.pendingReviews=state.pendingReviews.filter(item=>item.id!==review.id);reviewUi.current=null;$('#review-dialog').close();await refresh()}
  catch(error){$('#review-error').textContent=error.message}
  finally{reviewUi.busy=false}
}
async function resolvePermission(decision){
  const approval=(state.pendingApprovals||[]).find(item=>item.id===permissionUi.current);if(!approval||permissionUi.busy)return
  permissionUi.busy=true;document.querySelectorAll('.permission-actions button').forEach(button=>button.disabled=true);$('#permission-error').textContent='正在提交选择…'
  const feedback=$('#permission-feedback').value.trim(),resolved=decision==='DENY_ONCE'&&feedback?'DENY_WITH_FEEDBACK':decision
  try{await api(`/api/permissions/${approval.id}`,{method:'POST',body:JSON.stringify({decision:resolved,feedback,autoPolicy:$('#permission-auto-policy').value})});state.pendingApprovals=state.pendingApprovals.filter(item=>item.id!==approval.id);permissionUi.current=null;$('#permission-dialog').close();await refresh()}
  catch(error){$('#permission-error').textContent=error.message}
  finally{permissionUi.busy=false;document.querySelectorAll('.permission-actions button').forEach(button=>button.disabled=false)}
}
function renderUserQuestion(){const session=state.sessions.find(item=>item.id===state.active),dialog=$('#user-question-dialog');if(!dialog)return;const question=session?.awaitingUserQuestion;if(!question||state.userQuestionSuppressedSession===state.active){if(dialog.open)dialog.close();return}$('#user-question-text').textContent=question;if(!dialog.open){$('#user-question-answer').value='';$('#user-question-error').textContent='';dialog.showModal()}}
async function submitUserQuestion(event){event.preventDefault();const answer=$('#user-question-answer').value.trim(),session=state.sessions.find(item=>item.id===state.active);if(!answer||!session||session.running)return;const button=$('#user-question-form button[type="submit"]');button.disabled=true;$('#user-question-error').textContent='正在提交…';try{session.awaitingUserQuestion=null;state.userQuestionDismissed=null;state.userQuestionSuppressedSession=null;$('#user-question-dialog').close();await api(`/api/sessions/${state.active}/messages`,{method:'POST',body:JSON.stringify({content:answer})});await refresh()}catch(error){session.awaitingUserQuestion=error.message;state.userQuestionSuppressedSession=null;$('#user-question-error').textContent=error.message;if(!$('#user-question-dialog').open)$('#user-question-dialog').showModal()}finally{button.disabled=false}}
async function initGitRepository(){const session=state.sessions.find(item=>item.id===state.active);if(!session)return;gitUi.busy=true;gitUi.notice='正在初始化本地 Git 仓库…';gitUi.error=false;renderWorktrees();try{await api(`/api/sessions/${state.active}/git/init`,{method:'POST'});state.gitAvailable=true;gitUi.notice='本地 Git 仓库已创建';await refresh();await loadWorktreeGraph();await loadGitStatus()}catch(error){gitUi.notice=error.message;gitUi.error=true}finally{gitUi.busy=false;renderWorktrees();renderGitManager()}}
function openDeleteDialog(id){
  const session=state.sessions.find(item=>item.id===id);if(!session)return
  const dialog=$('#delete-dialog');$('#delete-session-id').value=id;$('#delete-heading').textContent=`删除「${session.title||'未命名会话'}」？`
  const managed=session.gitBranch&&session.gitBranch.startsWith('agentcode/')
  $('#delete-description').textContent=session.worktreePath?(managed?`将同时删除会话、Worktree 和 Git 分支 ${session.gitBranch}。`:'将删除会话记录。旧工作区需自行用 Git 清理。'):'将删除此会话的历史记录。此操作无法撤销。'
  $('#delete-force').checked=false;$('#delete-force-row').classList.add('hidden');$('#delete-error').textContent='';dialog.showModal()
}
async function submitDelete(event){
  event.preventDefault();const id=$('#delete-session-id').value,force=$('#delete-force').checked,submit=$('#delete-submit');submit.disabled=true;submit.textContent='正在删除…';$('#delete-error').textContent=''
  try{const body=await api(`/api/sessions/${id}?force=${force}`,{method:'DELETE'});state.expandedSessions.delete(id);state.active=body.active||null;$('#delete-dialog').close();state.transcript=[];transcriptUi.signature='';await refresh();if(body.notice)showRailStatus(body.notice)}
  catch(error){$('#delete-error').textContent=error.message;const session=state.sessions.find(item=>item.id===id);if(session?.worktreePath&&session.gitBranch?.startsWith('agentcode/'))$('#delete-force-row').classList.remove('hidden')}
  finally{submit.disabled=false;submit.textContent='删除'}
}
function normalizeContent(value){if(typeof value==='string')return value;if(Array.isArray(value))return value.map(x=>x?.text||'').filter(Boolean).join('\n');if(value&&typeof value==='object')return value.text||JSON.stringify(value,null,2);return String(value??'')}
function markdownHtml(message,content){return message.renderedHtml||`<p>${esc(content).replace(/\n/g,'<br>')}</p>`}
function messageHtml(m){const role=m.role||m.kind||'';const body=m.content??m.text??m.body??'';const content=normalizeContent(body);if(role==='user')return `<div class="bubble user">${esc(content)}</div>`;if(role==='assistant'||role==='assistant_raw'||role==='context_summary')return content.trim()?`<div class="bubble assistant md"${role==='context_summary'?'':' data-rich-fix'}>${markdownHtml(m,content)}</div>`:'';if(role==='progress'||role==='assistant_progress')return content.trim()?`<div class="bubble progress md">${markdownHtml(m,content)}</div>`:'';if(role==='tool'||role==='tool_result')return `<details class="tool ${m.isError||m.status==='error'?'error':''}"><summary class="tool-head"><b>${esc(m.toolName||'tool')}</b><span>${m.isError||m.status==='error'?'错误':'工具结果 · 点击展开'}</span></summary><div class="tool-body">${esc(content)}</div></details>`;if(role==='test_result')return `<details class="tool ${m.passed?'':'error'}" open><summary class="tool-head"><b>测试结果</b><span>${esc(m.display|| (m.passed?'测试通过':'测试失败'))}</span></summary><div class="tool-body">${esc((m.command||'')+'\n'+(m.summary||content))}</div></details>`;if(role==='verify_result')return `<details class="tool ${m.status==='PASSED'?'':'error'}" open><summary class="tool-head"><b>改后验证</b><span>${esc(m.display||content||'验证结论')}</span></summary><div class="tool-body">${esc(m.display||content)}</div></details>`;if(role==='assistant_tool_call')return `<details class="tool"><summary class="tool-head"><b>${esc(m.toolName)}</b><span>工具调用 · 点击展开</span></summary><div class="tool-body">${esc(JSON.stringify(m.input,null,2))}</div></details>`;return ''}
function rawBlocks(message){return Array.isArray(message.content)?message.content:[]}
function embeddedToolCalls(message){return rawBlocks(message).filter(block=>block?.type==='tool_use')}
function agentText(message){const role=message.role||message.kind||'';return ['assistant','assistant_raw','context_summary','progress','assistant_progress','assistant_stream'].includes(role)&&normalizeContent(message.content??message.text??message.body??'').trim()!==''}
function finalAgentText(message){const role=message.role||message.kind||'';return ['assistant','assistant_raw','context_summary'].includes(role)&&normalizeContent(message.content??message.text??message.body??'').trim()!==''}
function toolActivity(message){const role=message.role||message.kind||'';return role==='tool'||role==='tool_result'||role==='test_result'||role==='verify_result'||role==='assistant_tool_call'||embeddedToolCalls(message).length>0}
function mergedToolHtml(call,result){
  const name=call?.toolName||call?.name||result?.toolName||'tool',pending=!result,error=!!(result&&(result.isError||result.status==='error')),status=pending?'进行中':(error?'失败':'成功'),input=call?.input??call?.body??{},output=result?normalizeContent(result.content??result.text??result.body??''):''
  return `<details class="tool ${error?'error':''}" ${pending?'open':''}><summary class="tool-head"><b>${esc(name)}</b><span>${status} · 点击展开</span></summary><div class="tool-body">${esc(JSON.stringify(input,null,2))}${output?`\n\n${esc(output)}`:''}</div></details>`
}
function mergeProcessMessages(messages){
  const merged=[]
  for(let i=0;i<messages.length;i++){
    const message=messages[i],role=message.role||message.kind||'',next=messages[i+1],nextRole=next?(next.role||next.kind||''):''
    if((role==='assistant_tool_call'||role==='tool_start'||role==='tool')&&next&&nextRole==='tool_result'&&(!message.toolUseId||!next.toolUseId||message.toolUseId===next.toolUseId)&&((message.toolName||message.name)===(next.toolName||next.name))){
      merged.push({mergedTool:true,call:message,result:next});i++;continue
    }
    if(role==='assistant_tool_call'||role==='tool_start'||role==='tool'){merged.push({mergedTool:true,call:message,result:null});continue}
    merged.push(message)
  }
  return merged
}
function processMessageHtml(message,live=false){
  if(message?.mergedTool)return mergedToolHtml(message.call,message.result)
  const role=message.role||message.kind||'',parts=[]
  if(live&&(role==='thinking_live'||role==='assistant_stream'))return agentText(message)||role==='thinking_live'?streamShell(role):''
  if(role==='thinking_live')parts.push(`<div class="thinking-block live"><span>正在思考</span><p>${esc(normalizeContent(message.content))}</p></div>`)
  for(const block of rawBlocks(message))if(block?.type==='thinking'&&block.thinking)parts.push(`<div class="thinking-block"><span>思考</span><p>${esc(block.thinking)}</p></div>`)
  if(agentText(message))parts.push(`<div class="process-note md">${markdownHtml(message,normalizeContent(message.content??message.text??message.body??''))}</div>`)
  for(const call of embeddedToolCalls(message))parts.push(`<details class="tool tool-call"><summary class="tool-head"><b>${esc(call.name||'tool')}</b><span>工具调用 · 点击展开</span></summary><div class="tool-body">${esc(JSON.stringify(call.input??{},null,2))}</div></details>`)
  if(role==='tool'||role==='tool_result'||role==='test_result'||role==='verify_result'||role==='assistant_tool_call')parts.push(messageHtml(message))
  return parts.join('')
}
function turnGroups(messages){
  const turns=[]
  for(const message of messages){const role=message.role||message.kind||'';if(role==='system')continue;if(role==='user'||!turns.length)turns.push({user:role==='user'?message:null,messages:[]});if(role!=='user')turns.at(-1).messages.push(message)}
  return turns
}
function turnHtml(turn,index,running){
  const messages=turn.messages,lastTool=Math.max(-1,...messages.map((message,i)=>toolActivity(message)?i:-1)),finalIndex=running?-1:messages.reduce((found,message,i)=>finalAgentText(message)&&i>lastTool?i:found,-1),finalMessage=finalIndex>=0?messages[finalIndex]:null,process=mergeProcessMessages(messages.filter((_,i)=>i!==finalIndex)),toolCount=process.reduce((count,message)=>count+(message.mergedTool||embeddedToolCalls(message).length||((message.role||message.kind)==='assistant_tool_call'?1:0)),0),resultCount=process.filter(message=>message.mergedTool||['tool','tool_result'].includes(message.role||message.kind||'')).length,processHtml=process.map(message=>processMessageHtml(message,running)).join(''),metrics=turnMetricsText(turn),activity=state.turnActivity||{},elapsed=running?Math.max(0,Math.floor((Date.now()-(state.turnStartedAt||Date.now()))/1000)):0,action=activity.phase==='running_tool'?`正在执行 ${activity.detail||''}`:activity.phase==='compacting'?'正在压缩上下文':'正在等待模型',summary=running?`${elapsed}s · ${activity.toolCalls??toolCount} 次工具 · ${action}`:`查看执行过程${toolCount||resultCount?` · ${toolCount||resultCount} 次工具`:''}`
  return `<section class="chat-turn" data-turn-index="${index}">${turn.user?messageHtml(turn.user):''}${processHtml?`<details class="turn-process ${running?'running':''}" ${running?'open':''}><summary><span class="process-indicator">${running?'●':'◇'}</span><b>${summary}</b><span class="process-chevron">⌄</span></summary><div class="turn-process-body">${metrics?`<div class="turn-metrics">${esc(metrics)}</div>`:''}${processHtml}</div></details>`:''}${finalMessage?`<div class="turn-final"><div class="turn-final-label">Agent 最终回复</div>${messageHtml(finalMessage)}</div>`:''}${!processHtml&&metrics?`<div class="turn-metrics standalone">${esc(metrics)}</div>`:''}</section>`
}
// 统计可能挂在本轮任意一条消息上，取最后一条有效的。
function turnMetricsText(turn){const all=turn.user?[turn.user,...turn.messages]:turn.messages;for(let i=all.length-1;i>=0;i--){const display=all[i]?.turnMetrics?.display;if(typeof display==='string'&&display.trim())return display.trim()}return ''}
function streamShell(role){return role==='thinking_live'?'<div class="thinking-block live" data-stream="thinking_live"><span>正在思考</span><p></p></div>':'<div class="process-note md stream-note" data-stream="assistant_stream" data-rich-stream></div>'}
function updateStreamNodes(node,turn){
  const entries=turn.messages.filter(message=>{const role=message.role||message.kind||'';return role==='thinking_live'||(role==='assistant_stream'&&agentText(message))})
  node.querySelectorAll('[data-stream]').forEach((shell,i)=>{const entry=entries[i];if(!entry)return;const content=normalizeContent(entry.content)
    if(shell.dataset.stream==='thinking_live'){const text=shell.querySelector('p');if(text.textContent!==content)text.textContent=content;return}
    const html=markdownHtml(entry,content);if(shell._streamHtml===html)return;shell._streamHtml=html;shell.innerHTML=html;window.RichContent?.enhance(shell)})
}
function detailsKey(details){return details.classList.contains('turn-process')?'turn-process':details.querySelector('summary b')?.textContent||''}
function captureTurnState(node){return {details:[...node.querySelectorAll('details')].map(d=>({key:detailsKey(d),open:d.open,initial:d._initialOpen})),diagrams:window.RichContent?.captureState(node)||[]}}
// 用户手动展开或收起过的内容保持原样；没动过的跟随新的默认状态。
function restoreTurnState(node,saved){const rest=saved.details.slice();node.querySelectorAll('details').forEach(d=>{const key=detailsKey(d),i=rest.findIndex(item=>item.key===key);if(i<0)return;const [item]=rest.splice(i,1);if(item.open!==item.initial)d.open=item.open});window.RichContent?.restoreState(node,saved.diagrams)}
function buildTurnNode(html){const template=document.createElement('template');template.innerHTML=html;const node=template.content.firstElementChild;node.querySelectorAll('details').forEach(d=>{d._initialOpen=d.open});return node}
function patchTurns(host,turns,running,switched){
  if(switched||!turns.length||!transcriptUi.turns.length){host.replaceChildren();transcriptUi.turns=[]}
  if(!turns.length){host.innerHTML='<div class="empty"><div class="empty-icon">✦</div><h2>开始一次新的工程对话</h2><p>让 Agent 阅读代码、修改文件或解释当前工作区。所有工具调用都会留下可追溯记录。</p></div>';return}
  turns.forEach((turn,index)=>{
    const live=running&&index===turns.length-1,html=turnHtml(turn,index,live),previous=transcriptUi.turns[index]
    // 进行中的摘要每秒变化，比较时排除它，只原地更新文字。
    const summary=live?html.match(/<span class="process-indicator">●<\/span><b>([\s\S]*?)<\/b>/):null,key=summary?html.replace(summary[0],()=>''):html
    let current=previous
    if(previous&&previous.key===key&&previous.node.parentNode===host){if(summary){const label=previous.node.querySelector('.turn-process > summary b');if(label&&label.innerHTML!==summary[1])label.innerHTML=summary[1]}}
    else{const saved=previous?captureTurnState(previous.node):null,node=buildTurnNode(html);if(previous&&previous.node.parentNode===host)previous.node.replaceWith(node);else host.append(node);window.RichContent?.enhance(node);if(saved)restoreTurnState(node,saved);current=transcriptUi.turns[index]={key,node}}
    if(live)updateStreamNodes(current.node,turn)
  })
  transcriptUi.turns.splice(turns.length).forEach(item=>item.node.remove())
}
function transcriptSignature(session){return `${state.active}:${session?.running?1:0}:${JSON.stringify(state.transcript)}`}
function renderTranscript(session){
  const host=$('#transcript'),signature=transcriptSignature(session);if(signature===transcriptUi.signature)return
  const switched=transcriptUi.session!==state.active,wasPinned=transcriptUi.pinned,hostRect=host.getBoundingClientRect(),anchor=[...host.querySelectorAll('.chat-turn')].find(row=>row.getBoundingClientRect().bottom>hostRect.top),anchorIndex=anchor?.dataset.turnIndex,anchorTop=anchor?anchor.getBoundingClientRect().top-hostRect.top:0
  patchTurns(host,turnGroups(state.transcript),!!session?.running,switched)
  transcriptUi.session=state.active;transcriptUi.signature=signature
  // 同步贴底，避免两次更新之间的滚动事件误判为用户上翻。
  if(switched||wasPinned){host.scrollTop=host.scrollHeight;transcriptUi.pinned=true}
  requestAnimationFrame(()=>{if(switched||wasPinned){host.scrollTop=host.scrollHeight;transcriptUi.pinned=true;return}const restored=anchorIndex===undefined?null:host.querySelector(`[data-turn-index="${anchorIndex}"]`);if(restored)host.scrollTop+=restored.getBoundingClientRect().top-host.getBoundingClientRect().top-anchorTop})
}
// 图异步绘制完成后保持滚动位置。
window.RichContent?.onLayout((node,change)=>{const host=$('#transcript');if(!host.contains(node)){change();return}const before=node.getBoundingClientRect(),above=before.bottom<=host.getBoundingClientRect().top;change();if(transcriptUi.pinned)host.scrollTop=host.scrollHeight;else if(above)host.scrollTop+=node.getBoundingClientRect().height-before.height})
$('#transcript').addEventListener('scroll',()=>{const host=$('#transcript');transcriptUi.pinned=host.scrollHeight-host.clientHeight-host.scrollTop<=32},{passive:true})
async function refresh(){const s=await api('/api/state');state.sessions=s.sessions;state.metrics=s.metrics;state.contextWindow=s.contextWindow||0;state.workspace=s.workspace||'';state.model=s.model||'';state.protocol=s.protocol||'';state.gitAvailable=!!s.gitAvailable;state.rootChangedFiles=s.rootChangedFiles||0;state.worktrees=s.worktrees||[];if(s.worktreeGraph)state.worktreeGraph=s.worktreeGraph;state.pendingApprovals=s.pendingApprovals||[];state.pendingReviews=s.pendingReviews||[];state.pendingPlanConfirm=s.pendingPlanConfirm||[];state.pendingDeliveryConfirm=s.pendingDeliveryConfirm||[];state.pendingSecretReads=s.pendingSecretReads||[];state.pendingCommandApproval=s.pendingCommandApproval||[];if(!state.active&&state.sessions[0])state.active=state.sessions[0].id;await refreshMcpStatus();if(!state.treeReady){ensureActivePathExpanded();state.treeReady=true}const active=state.sessions.find(x=>x.id===state.active),tasks=[];if(state.active&&(!active?.running||!state.transcript.length))tasks.push(loadTranscript());if(state.active)tasks.push(Promise.allSettled([loadBoardData(),loadReflectionData()]));render();await Promise.allSettled(tasks);render()}
function showRailStatus(message,error=false){const box=$('#rail-eval');box.innerHTML=`<span class="${error?'rail-error':'rail-success'}">${esc(message)}</span>`;setTimeout(()=>render(),2600)}
function trendChart(series,keys,colors,unit){if(!series.length)return '<div class="trend-empty">当前日期暂无记录</div>';return `<div class="trend-chart-wrap"><canvas class="trend-canvas" data-chart-unit="${unit}" aria-label="横轴为时间，纵轴单位为 ${unit}"></canvas></div>`}
function renderCharts(tokenSeries,errorSeries){
  if(typeof Chart==='undefined')return;
  document.querySelectorAll('.trend-canvas').forEach(canvas=>{if(canvas._chart)canvas._chart.destroy()});
  const times=[...tokenSeries,...errorSeries].map(p=>Date.parse(p.time)).filter(Number.isFinite);let start=Date.parse(`${state.evaluationDay}T00:00:00`),end=start+86400000;
  if(state.evaluationTimeScale==='auto'&&times.length){const lo=Math.min(...times),hi=Math.max(...times),padding=Math.max(15*60*1000,(hi-lo)*.08);start=lo-padding;end=hi+padding;if(end-start<30*60*1000){const mid=(start+end)/2;start=mid-15*60*1000;end=mid+15*60*1000}}
  const span=end-start,tickFormat=span<=6*3600000?{hour:'2-digit',minute:'2-digit'}:span<=2*86400000?{month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit'}:{month:'numeric',day:'numeric'};
  const common={responsive:true,maintainAspectRatio:false,animation:false,interaction:{mode:'index',intersect:false},plugins:{legend:{display:false},tooltip:{callbacks:{title(items){return items[0]?new Date(items[0].parsed.x).toLocaleString('zh-CN',{month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit'}):''}}}},scales:{x:{type:'linear',min:start,max:end,grid:{color:'#edf1f5'},ticks:{maxTicksLimit:7,autoSkip:true,callback:v=>new Date(v).toLocaleString('zh-CN',tickFormat)}},y:{beginAtZero:true,grid:{color:'#edf1f5'},ticks:{callback:v=>Number(v).toLocaleString()}}}};
  const tokenCanvas=document.querySelector('.trend-canvas[data-chart-unit="tokens"]');
  if(tokenCanvas)tokenCanvas._chart=new Chart(tokenCanvas,{type:'line',data:{datasets:[['inputTokens','输入 tokens','#246bfd'],['outputTokens','输出 tokens','#2c9b72'],['contextTokens','上下文总 tokens','#8b5cf6'],['cacheReadTokens','缓存命中 tokens','#d28a20']].map(([key,label,color])=>({label,borderColor:color,backgroundColor:color,pointRadius:2,borderWidth:2,tension:.25,data:tokenSeries.map(p=>({x:Date.parse(p.time),y:Number(key==='cacheReadTokens'?(p.cacheReadTokens??p.cachedTokens??p.promptCacheHitTokens):p[key])||0}))}))},options:common});
  const errorCanvas=document.querySelector('.trend-canvas[data-chart-unit="%"]');
  if(errorCanvas)errorCanvas._chart=new Chart(errorCanvas,{type:'line',data:{datasets:[{label:'工具正确率',borderColor:'#d28a20',backgroundColor:'#d28a20',pointRadius:2,borderWidth:2,tension:.25,data:errorSeries.map(p=>({x:Date.parse(p.time),y:(Number(p.rate)||0)*100}))}]},options:{...common,scales:{...common.scales,y:{...common.scales.y,max:100,ticks:{callback:v=>`${v}%`}}}}});
}
function addTrendEnhancements(tokenSeries){const charts=document.querySelectorAll('.trend-chart-wrap');charts.forEach((wrap,index)=>{const svg=wrap.querySelector('.trend-chart');if(!svg)return;const first=index===0?tokenSeries[0]?.time:null,last=index===0?tokenSeries.at(-1)?.time:null;if(!wrap.querySelector('.trend-x-label')){const labels=document.createElement('div');labels.className='trend-x-label';labels.innerHTML=`<span>${first?new Date(first).toLocaleTimeString():''}</span><span>时间</span><span>${last?new Date(last).toLocaleTimeString():''}</span>`;wrap.appendChild(labels)}if(index===0&&tokenSeries.some(point=>Number(point.cacheReadTokens)>0)){const values=tokenSeries.map(point=>Number(point.cacheReadTokens)||0),max=Math.max(1,...tokenSeries.flatMap(point=>['inputTokens','outputTokens','contextTokens','cacheReadTokens'].map(key=>Number(point[key])||0))),width=360,height=184,left=44,right=12,top=12,bottom=30,plotW=width-left-right,plotH=height-top-bottom,points=values.map((value,i)=>`${left+(values.length===1?plotW/2:i*plotW/(values.length-1))},${top+plotH-(value/max)*plotH}`).join(' '),line=document.createElementNS('http://www.w3.org/2000/svg','polyline');line.setAttribute('points',points);line.setAttribute('fill','none');line.setAttribute('stroke','#d28a20');line.setAttribute('stroke-width','2.5');line.setAttribute('vector-effect','non-scaling-stroke');line.setAttribute('class','cache-hit-line');svg.appendChild(line)}});const legend=document.querySelector('.board-chart .chart-legend');if(legend&&!legend.querySelector('.cache-hit-legend')){const item=document.createElement('span');item.className='cache-hit-legend';item.innerHTML='<i class="legend-line amber"></i>缓存命中 tokens';legend.appendChild(item)}}
function dayKey(time){return time?new Date(time).toISOString().slice(0,10):''}
function availableDays(...series){return [...new Set(series.flat().map(point=>dayKey(point.time)).filter(Boolean))].sort().reverse()}
function dayLabel(day){if(!day)return '';const date=new Date(`${day}T00:00:00`);return date.toLocaleDateString('zh-CN',{year:'numeric',month:'long',day:'numeric',weekday:'short'})}
function downsampleSeries(series,limit=80){if(series.length<=limit)return series;const step=(series.length-1)/(limit-1),result=[];for(let i=0;i<limit;i++)result.push(series[Math.round(i*step)]);return result}
function alignTrendToTime(series,keys,unit,chartIndex=0){const chart=document.querySelectorAll('.trend-chart')[chartIndex];if(!chart||!series.length)return;const width=360,height=184,left=44,right=12,top=12,bottom=30,plotW=width-left-right,plotH=height-top-bottom,scale=unit==='%'?100:1,max=Math.max(1,...series.flatMap(point=>keys.map(key=>(Number(point[key])||0)*scale))),dayStart=Date.parse(`${state.evaluationDay}T00:00:00`),dayEnd=dayStart+86400000,xAt=point=>left+Math.max(0,Math.min(1,(Date.parse(point.time)-dayStart)/(dayEnd-dayStart)))*plotW,yAt=value=>top+plotH-(value/max)*plotH;chart.querySelectorAll('polyline').forEach((line,lineIndex)=>{const key=keys[lineIndex]||'cacheReadTokens';const points=series.map(point=>`${xAt(point)},${yAt((Number(point[key])||0)*scale)}`).join(' ');line.setAttribute('points',points)})}
function bindEvaluationDay(days){const toolbar=$('.board-toolbar');if(!toolbar)return;let select=toolbar.querySelector('.evaluation-day');if(!select){select=document.createElement('select');select.className='evaluation-day';toolbar.appendChild(select)}select.innerHTML=days.map(day=>`<option value="${day}" ${day===state.evaluationDay?'selected':''}>${dayLabel(day)}</option>`).join('');select.onchange=()=>{state.evaluationDay=select.value;boardUi.signature='';renderBoard()}}
function bindEvaluationTimeScale(){const scope=$('.board-scope');if(!scope)return;let select=scope.querySelector('.evaluation-time-scale');if(!select){select=document.createElement('select');select.className='evaluation-time-scale';select.setAttribute('aria-label','时间范围');select.innerHTML='<option value="auto">自适应时间</option><option value="day">全天 00:00–24:00</option>';scope.prepend(select)}select.value=state.evaluationTimeScale;select.onchange=()=>{state.evaluationTimeScale=select.value;boardUi.signature='';renderBoard()}}
function renderBoard(){
  const session=state.sessions.find(x=>x.id===state.active),evaluation=state.evaluation||{},m=evaluation.metrics||{},scope=state.boardMode==='project'?'当前项目':'当前会话',allTokenSeries=evaluation.tokenSeries||[],allErrorSeries=evaluation.toolSuccessSeries||[],cacheRate=Number(m.cacheHitRate||0),experienceRate=Number(m.experienceHitRate||0),toolRate=Number(m.toolSuccessRate||0),toolRateText=`${(toolRate*100).toFixed(1)}%`,toolErrors=Number(m.toolErrors||0),toolCalls=Number(m.toolCalls||0)
  const days=availableDays(allTokenSeries,allErrorSeries);if(!state.evaluationDay||!days.includes(state.evaluationDay))state.evaluationDay=days[0]||'';const tokenSeries=downsampleSeries(allTokenSeries.filter(point=>dayKey(point.time)===state.evaluationDay)),errorSeries=downsampleSeries(allErrorSeries.filter(point=>dayKey(point.time)===state.evaluationDay)),reflections=state.reflections||{reflections:[],bullets:[]},reflectionScope=state.reflectionMode==='project'?'当前项目':'当前会话',reflectionRows=(reflections.reflections||[]).slice(0,12)
  const signature=JSON.stringify([state.active,state.boardMode,state.reflectionMode,evaluation,reflections]);if(signature===boardUi.signature)return;const oldList=$('.reflection-list');if(oldList)boardUi.reflectionScrollTop=oldList.scrollTop;boardUi.signature=signature
  const metricCards=[['turns','完成轮次'],['toolCalls','工具调用'],['toolSuccessRate','工具正确率'],['cacheHitRate','缓存命中率'],['experienceHitRate','经验命中率'],['contextTokens','上下文 tokens']];
  const cards=metricCards.map(([k,l])=>{const value=k==='toolSuccessRate'?toolRateText:k==='cacheHitRate'?`${(cacheRate*100).toFixed(1)}%`:k==='experienceHitRate'?`${(experienceRate*100).toFixed(1)}%`:(m[k]||0).toLocaleString();return `<div class="board-card"><b>${value}</b><span>${l}${k==='toolSuccessRate'?` · ${toolCalls-toolErrors}/${toolCalls}`:''}</span></div>`}).join('');
  const experienceChain=evaluation.experienceChain||'还没有可查看的记录。请先完成一轮任务。';$('#board').innerHTML=`<div class="board-toolbar"><div><b>运行评估</b><small>${scope} · 指标只统计选定范围，数据持久化保存</small></div><div class="board-scope"><button class="${state.boardMode==='session'?'active':''}" data-board-scope="session">当前会话</button><button class="${state.boardMode==='project'?'active':''}" data-board-scope="project">当前项目</button></div></div><div class="board-grid">${cards}</div><div class="board-chart"><div class="board-chart-head"><b>Token 使用趋势</b><span>横轴：时间 · 纵轴：tokens · 输入、输出、上下文总量</span></div>${trendChart(tokenSeries,['inputTokens','outputTokens','contextTokens'],['#246bfd','#2c9b72','#8b5cf6'],'tokens')}<div class="chart-legend"><span><i class="legend-line blue"></i>输入 tokens</span><span><i class="legend-line green"></i>输出 tokens</span><span><i class="legend-line purple"></i>上下文总 tokens</span></div></div><div class="board-chart error-chart"><div class="board-chart-head"><b>工具正确率趋势</b><span>横轴：时间 · 纵轴：正确率 · ${toolCalls-toolErrors}/${toolCalls} 次</span></div>${trendChart(errorSeries,['rate'],['#d28a20'],'%')}<div class="chart-legend"><span><i class="legend-line amber"></i>工具正确率</span></div></div><details class="reflection-panel" open><summary><b>最近一轮经验链</b><span>只显示当前会话最近一轮已完成任务</span></summary><pre class="experience-chain">${esc(experienceChain)}</pre></details><details class="reflection-panel" open><summary><b>反思与 Bullet</b><span>${reflectionRows.length?'已读取本地记录':(reflections.scopeNote||'当前范围暂无记录')}</span></summary><div class="reflection-scope"><button class="${state.reflectionMode==='session'?'active':''}" data-reflection-scope="session">当前会话</button><button class="${state.reflectionMode==='project'?'active':''}" data-reflection-scope="project">当前项目</button></div><div class="reflection-list">${reflectionRows.length?reflectionRows.map(item=>`<button class="memory-row" data-memory-id="${esc(item.id)}" data-memory-type="${item.bulletId?'bullet':'reflection'}"><small>${item.bulletId?'Bullet':'反思'} · ${esc(item.updatedAt||'')}</small><b>${esc(item.title||'未命名')}</b></button>`).join(''):`<div class="reflection-empty">${esc(reflections.scopeNote||'没有找到对应范围的反思或 Bullet 文件')}</div>`}</div></details>`
  renderCharts(tokenSeries,errorSeries);bindEvaluationDay(days);bindEvaluationTimeScale();
  document.querySelectorAll('[data-memory-id]').forEach(button=>button.onclick=()=>{const item=(state.reflections?.reflections||[]).find(x=>x.id===button.dataset.memoryId);if(item)openMemoryPreview(item,'reflection')})
  document.querySelectorAll('.trend-x-label').forEach(label=>{label.innerHTML='<span>00:00</span><span>06:00</span><span>12:00</span><span>18:00</span><span>24:00</span>'});document.querySelectorAll('[data-board-scope]').forEach(button=>button.onclick=async()=>{state.boardMode=button.dataset.boardScope;await loadBoardData();renderBoard()})
  document.querySelectorAll('[data-reflection-scope]').forEach(button=>button.onclick=async()=>{state.reflectionMode=button.dataset.reflectionScope;await loadReflectionData();renderBoard()})
  requestAnimationFrame(()=>{const list=$('.reflection-list');if(list)list.scrollTop=boardUi.reflectionScrollTop})
}
async function loadBoardData(){state.evaluation=await api(`/api/evaluation?scope=${state.boardMode}&sessionId=${encodeURIComponent(state.active||'')}`)}
async function loadReflectionData(){state.reflections=await api(`/api/reflections?scope=${state.reflectionMode}&sessionId=${encodeURIComponent(state.active||'')}`)}
async function renderTodos(){try{
  const body=await api(`/api/todos?sessionId=${encodeURIComponent(state.active||'')}`),history=state.todoMode==='history'
  document.querySelectorAll('.todo-tab').forEach(btn=>btn.classList.toggle('active',btn.dataset.todoView===state.todoMode))
  const groups=(body.groups||[]).map(group=>({...group,visibleEntries:group.entries.filter(item=>history?item.status==='completed':item.status!=='completed')})).filter(group=>group.visibleEntries.length)
  $('#rail-todo').innerHTML=groups.length?groups.slice(0,4).map(g=>`<div class="todo-group"><div class="todo-group-head"><b title="${esc(g.title)}">${esc(g.title)}</b><span>${g.visibleEntries.length} 项</span></div>${g.visibleEntries.slice(0,6).map(t=>`<div class="todo-row"><button class="todo-check ${t.status}" data-todo-id="${esc(t.id)}" data-todo-op="${t.status==='completed'?'restore':'complete'}" title="${t.status==='completed'?'恢复到当前':'标记完成'}">${t.status==='completed'?'✓':''}</button><span class="todo-text ${t.status==='completed'?'done':''}" title="${esc(t.content)}">${esc(t.content)}</span><button class="todo-delete" data-todo-id="${esc(t.id)}" data-todo-op="delete" title="删除">×</button></div>`).join('')}</div>`).join(''):`<div class="todo-empty"><span>${history?'✓':'○'}</span>${history?'暂无历史 Todo':'当前没有待处理 Todo'}</div>`
  document.querySelectorAll('[data-todo-op]').forEach(btn=>btn.onclick=async()=>{btn.disabled=true;try{await api(`/api/todos/${btn.dataset.todoId}`,{method:'POST',body:JSON.stringify({operation:btn.dataset.todoOp,sessionId:state.active})});await renderTodos();showRailStatus('Todo 已更新')}catch(err){btn.disabled=false;showRailStatus(err.message,true)}})
}catch(err){$('#rail-todo').textContent='Todo 暂不可用';$('#rail-eval').innerHTML=`<span class="rail-error">${esc(err.message)}</span>`}}
let renameBusy=false
function closeRename(){const input=$('#rename-input');input.classList.add('hidden');$('#session-title').classList.remove('hidden');$('#rename-session').classList.remove('hidden');renameBusy=false}
function beginRename(){const session=state.sessions.find(x=>x.id===state.active);if(!session)return;const input=$('#rename-input');input.value=session.title||'';$('#session-title').classList.add('hidden');$('#rename-session').classList.add('hidden');input.classList.remove('hidden');input.focus();input.select()}
async function saveRename(){if(renameBusy)return;const session=state.sessions.find(x=>x.id===state.active),title=$('#rename-input').value.replace(/\s+/g,' ').trim();if(!session||!title||title===session.title){closeRename();return}renameBusy=true;try{const body=await api(`/api/sessions/${session.id}/rename`,{method:'POST',body:JSON.stringify({title})});state.active=body.active||state.active;closeRename();await refresh();showRailStatus('会话标题已更新')}catch(err){renameBusy=false;showRailStatus(err.message,true);$('#rename-input').focus()}}
async function selectSession(id){state.active=id;state.userQuestionDismissed=null;state.userQuestionSuppressedSession=null;state.events=[];ensureActivePathExpanded();await loadTranscript();await Promise.allSettled([loadBoardData(),loadReflectionData()]);render();if(state.railView==='files')loadFiles();if(state.railView==='worktrees')loadGitStatus()}
async function loadTranscript(){if(!state.active)return;const [transcript,trace]=await Promise.all([api(`/api/sessions/${state.active}/transcript`),api(`/api/sessions/${state.active}/trace`)]);state.transcript=transcript;state.events=trace.events||[];replayVerifyEvents(state.events);const session=state.sessions.find(item=>item.id===state.active),notice=session?.strategyTurnNotice||'';if(notice&&!state.transcript.some(item=>(item.content||'')===notice))state.transcript.push({role:'progress',content:notice})}
function replayVerifyEvents(events){for(const event of events||[]){if(event.sessionId&&event.sessionId!==state.active)continue;if(event.type==='verify_start'){const text=event.payload?.content||('正在验证：'+(event.payload?.command||''));if(text&&!state.transcript.some(item=>(item.content||'')===text))state.transcript.push({role:'progress',content:text})}if(event.type==='verify_result'){const display=event.payload?.display||event.payload?.content||'';if(display&&!state.transcript.some(item=>(item.role||item.kind)==='verify_result'&&(item.display||item.content)===display))state.transcript.push({role:'verify_result',status:event.payload?.status,command:event.payload?.command,summary:event.payload?.summary,display,content:display})}if(event.type==='progress'&&(event.payload?.content||'').includes('仓库摘要已按当前任务裁剪')){const text=event.payload.content;if(!state.transcript.some(item=>(item.content||'')===text))state.transcript.push({role:'progress',content:text,renderedHtml:event.payload.renderedHtml})}}}
let newSessionBusy=false
async function newSession(){
  if(newSessionBusy)return
  newSessionBusy=true;newSessionButton.disabled=true
  try{const s=await api('/api/sessions',{method:'POST',body:'{}'});state.active=s.active||null;await refresh()}
  catch(err){showRailStatus(err.message,true)}
  finally{newSessionBusy=false;newSessionButton.disabled=false}
}
let renderFrame=0
let refreshTimer=0
const seenEventIds=new Set()
function scheduleRender(){if(renderFrame)return;renderFrame=requestAnimationFrame(()=>{renderFrame=0;render()})}
function scheduleRefresh(delay=180){if(refreshTimer)return;refreshTimer=setTimeout(()=>{refreshTimer=0;refresh().catch(()=>{})},delay)}
function appendStream(role,delta){const last=state.transcript.at(-1);if(last?.role===role)last.content+=delta;else state.transcript.push({role,content:delta})}
const STREAM_RENDER_LIMIT=50000
function appendAssistantStream(payload){
  const delta=payload?.delta||'',html=typeof payload?.renderedHtml==='string'?payload.renderedHtml:'';let entry=state.transcript.at(-1)
  if(entry?.role!=='assistant_stream'){if(!delta)return;entry={role:'assistant_stream',content:''};state.transcript.push(entry)}
  entry.content+=delta
  // 超过上限后服务端不再下发 HTML，退回纯文本。
  if(html)entry.renderedHtml=html;else if(entry.content.length>STREAM_RENDER_LIMIT)delete entry.renderedHtml
}
function streamKey(content){return normalizeContent(content).replace(/\s+/g,' ').trim()}
function consumeCurrentStream(){for(let i=state.transcript.length-1;i>=0;i--){const message=state.transcript[i],role=message.role||message.kind||'';if(role==='assistant_stream'){state.transcript.splice(i,1);return}if(toolActivity(message)||role==='user')return}}
function addEvent(e){if(e.eventId&&seenEventIds.has(e.eventId))return;if(e.eventId){seenEventIds.add(e.eventId);if(seenEventIds.size>1000)seenEventIds.delete(seenEventIds.values().next().value)}state.events.push(e);if(e.type==='user_question'){const session=state.sessions.find(item=>item.id===e.sessionId);if(session)session.awaitingUserQuestion=e.payload.question||''}if(e.type==='thinking_delta')appendStream('thinking_live',e.payload.delta||'');if(e.type==='assistant_delta')appendAssistantStream(e.payload);if(e.type==='assistant_message'){consumeCurrentStream();state.transcript.push({role:'assistant',content:e.payload.content,renderedHtml:e.payload.renderedHtml})}if(e.type==='progress'){consumeCurrentStream();const last=state.transcript.at(-1);if((last?.role||last?.kind)==='progress'&&streamKey(last.content)===streamKey(e.payload.content)){last.renderedHtml=e.payload.renderedHtml}else state.transcript.push({role:'progress',content:e.payload.content,renderedHtml:e.payload.renderedHtml})}if(e.type==='user_message'){state.transcript.push({role:'user',content:e.payload.content});state.turnStartedAt=Date.now();state.turnActivity={phase:'waiting_model',toolCalls:0}}if(e.type==='strategy_notice'&&e.payload.text)state.transcript.push({role:'progress',content:e.payload.text});if(e.type==='turn_activity'){state.turnActivity=e.payload||{};if(!state.turnStartedAt)state.turnStartedAt=Date.now()-(e.payload.elapsedMillis||0)}if(e.type==='tool_start')state.transcript.push({role:'assistant_tool_call',toolName:e.payload.name,input:e.payload.input});if(e.type==='tool_result'){state.transcript.push({role:'tool_result',toolName:e.payload.name,content:e.payload.output,isError:e.payload.error});if(state.railView==='files')loadFiles()}if(e.type==='test_result'){state.transcript.push({role:'test_result',command:e.payload.command,passed:e.payload.passed,summary:e.payload.summary,display:e.payload.display,content:e.payload.display||e.payload.summary})}if(e.type==='verify_start'){consumeCurrentStream();const text=e.payload.content||('正在验证：'+(e.payload.command||''));if(text)state.transcript.push({role:'progress',content:text})}if(e.type==='verify_result'){consumeCurrentStream();state.transcript.push({role:'verify_result',status:e.payload.status,command:e.payload.command,summary:e.payload.summary,display:e.payload.display,content:e.payload.display||e.payload.content})}if(e.type==='explore_start'||e.type==='explore_end'){consumeCurrentStream();const text=e.payload.content||(e.type==='explore_start'?'只读探索已开始':'');if(text)state.transcript.push({role:'progress',content:text})}if(e.type==='turn_error'){consumeCurrentStream();const reason=e.payload.message||'本轮失败';const next=e.payload.nextStep||'';state.transcript.push({role:'assistant',content:next?reason+'\n'+next:reason})}if(e.type==='turn_cancelled'){consumeCurrentStream();state.transcript.push({role:'assistant',content:'(Interrupted)'});state.turnActivity=null}scheduleRender()}
$('#new-session').onclick=newSession
$('#toggle-left').onclick=()=>{leftCollapsed=!leftCollapsed;applyShellState();saveShellState();queueMapLinks()}
$('#toggle-right').onclick=()=>{rightCollapsed=!rightCollapsed;applyShellState();saveShellState();queueMapLinks()}
document.querySelectorAll('.rail-tab').forEach(button=>button.onclick=()=>setRailView(button.dataset.railView))
$('#config-form').onsubmit=saveConfig
$('#config-effort').onchange=updateEffortHint;updateEffortHint()
$('#key-form').onsubmit=event=>{event.preventDefault();saveKey(false)}
$('#clear-key').onclick=()=>saveKey(true)
$('#fork-form').onsubmit=submitFork
$('#fork-cancel').onclick=()=>$('#fork-dialog').close()
$('#fork-dialog').onclick=event=>{if(event.target===$('#fork-dialog'))$('#fork-dialog').close()}
document.querySelectorAll('input[name="fork-mode"]').forEach(input=>input.onchange=updateForkMode)
$('#delete-session').onclick=()=>openDeleteDialog(state.active)
$('#delete-form').onsubmit=submitDelete
$('#delete-cancel').onclick=()=>$('#delete-dialog').close()
$('#delete-dialog').onclick=event=>{if(event.target===$('#delete-dialog'))$('#delete-dialog').close()}
$('#git-file-close').onclick=()=>$('#git-file-dialog').close()
$('#git-file-dialog').addEventListener('close',()=>{if(!$('#git-file-dialog').open)$('#git-file-content').replaceChildren()})
$('#git-file-dialog').onclick=event=>{if(event.target===$('#git-file-dialog'))$('#git-file-dialog').close()}
document.querySelectorAll('[data-git-preview]').forEach(button=>button.onclick=()=>{if(gitUi.previewKind==='memory'){const wanted=button.dataset.gitPreview==='diff'?'reflection':'bullet',item=gitUi.memoryItems.find(x=>x.memoryType===wanted);if(item)openMemoryPreview(item,wanted)}else{const kind=button.dataset.gitPreview,view=kind==='rendered'?'rendered':kind==='file'&&gitUi.previewRenderedHtml?'source':undefined;if(view&&gitUi.previewMode==='file'&&gitUi.previewRenderedHtml){if(gitUi.previewView!==view){gitUi.previewView=view;renderGitFileDialog()}}else loadGitPreview(kind==='rendered'?'file':kind,view)}})
$('#git-file-copy').onclick=async()=>{try{await navigator.clipboard.writeText(gitUi.previewContent||'');$('#git-file-copy').textContent='已复制';setTimeout(()=>{$('#git-file-copy').textContent='复制'},1200)}catch{$('#git-file-footnote').textContent='浏览器未允许复制，请在内容区手动选择'}}
$('#permission-dialog').addEventListener('cancel',event=>event.preventDefault())
$('#review-dialog').addEventListener('cancel',event=>event.preventDefault())
$('#plan-confirm-dialog').addEventListener('cancel',event=>event.preventDefault())
$('#delivery-confirm-dialog').addEventListener('cancel',event=>event.preventDefault())
$('#secret-read-dialog').addEventListener('cancel',event=>event.preventDefault())
$('#command-approval-dialog').addEventListener('cancel',event=>event.preventDefault())
document.querySelectorAll('[data-plan-choice]').forEach(button=>button.onclick=()=>resolvePlanConfirm(button.dataset.planChoice))
document.querySelectorAll('[data-secret-read]').forEach(button=>button.onclick=()=>resolveSecretRead(button.dataset.secretRead==='allow'))
document.querySelectorAll('[data-command-approval]').forEach(button=>button.onclick=()=>resolveCommandApproval(button.dataset.commandApproval))
$('#review-accept').onclick=()=>resolveFileReview(true,false)
$('#review-reject').onclick=()=>resolveFileReview(false,false)
$('#review-feedback-reject').onclick=()=>resolveFileReview(false,true)
$('#review-expand').onclick=()=>{const review=(state.pendingReviews||[]).find(item=>item.id===reviewUi.current);if(!review)return;reviewUi.expanded=true;$('#review-diff').textContent=reviewPreview(review.diff,true);$('#review-expand').classList.add('hidden')}
$('#user-question-form').onsubmit=submitUserQuestion
$('#user-question-cancel').onclick=()=>{state.userQuestionSuppressedSession=state.active;state.userQuestionDismissed='closed';$('#user-question-dialog').close()}
$('#user-question-dialog').addEventListener('cancel',event=>{event.preventDefault();state.userQuestionSuppressedSession=state.active;state.userQuestionDismissed='closed';$('#user-question-dialog').close()})
$('#user-question-dialog').addEventListener('close',()=>{if(state.active&&state.sessions.find(item=>item.id===state.active)?.awaitingUserQuestion&&!state.userQuestionSuppressedSession)state.userQuestionSuppressedSession=state.active})
document.querySelectorAll('[data-permission-decision]').forEach(button=>button.onclick=()=>resolvePermission(button.dataset.permissionDecision))
$('[data-permission-action="deny"]').onclick=()=>resolvePermission('DENY_ONCE')
$('#permission-auto-policy').onchange=event=>$('#permission-dialog').classList.toggle('auto-all',event.target.value==='ALL')
if($('#mode-select'))$('#mode-select').onchange=switchSessionMode
$('#rename-session').onclick=beginRename
$('#rename-input').onkeydown=e=>{if(e.key==='Enter'){e.preventDefault();saveRename()}if(e.key==='Escape'){e.preventDefault();closeRename()}}
$('#rename-input').onblur=()=>{if(!renameBusy)saveRename()}
document.querySelectorAll('.todo-tab').forEach(btn=>btn.onclick=()=>{state.todoMode=btn.dataset.todoView;renderTodos()})
$('#export-trace').onclick=()=>{if(state.active)window.open(`/api/sessions/${state.active}/trace`,'_blank')}
$('#composer').onsubmit=async e=>{e.preventDefault();const text=$('#prompt').value.trim(),session=state.sessions.find(item=>item.id===state.active);if(!text||!session||session.running)return;state.userQuestionSuppressedSession=null;session.running=true;state.turnStartedAt=Date.now();state.turnActivity={phase:'waiting_model',toolCalls:0};render();try{await api(`/api/sessions/${state.active}/messages`,{method:'POST',body:JSON.stringify({content:text})});$('#prompt').value='';await refresh()}catch(error){session.running=false;showRailStatus(error.message,true);render()}}
$('.send').onclick=async event=>{const session=state.sessions.find(item=>item.id===state.active);if(!session?.running)return;event.preventDefault();try{await api(`/api/sessions/${state.active}/cancel`,{method:'POST',body:'{}'});$('#session-meta').textContent='正在停止…';$('#session-meta').classList.remove('hidden');await refresh()}catch(error){showRailStatus(error.message,true)}}
document.body.insertAdjacentHTML('beforeend',`<dialog id="workspace-dialog" class="workspace-dialog"><div class="workspace-shell"><div class="workspace-head"><div><div class="workspace-kicker">工作区</div><h2>选择要打开的工作区</h2></div><div class="workspace-head-actions"><button type="button" id="workspace-up" class="rail-secondary">↑ 上一级</button><button type="button" id="workspace-close" class="git-file-close" aria-label="关闭">×</button></div></div><div class="workspace-bar"><span id="workspace-current-path" class="workspace-path"></span><select id="workspace-roots" class="workspace-roots hidden" title="切换磁盘"></select></div><div id="workspace-list" class="workspace-list"></div><div id="workspace-error" class="fork-error"></div><div class="workspace-foot"><span class="workspace-hint">切换后当前页面原地刷新，不新开服务</span><button type="button" id="workspace-pick" class="rail-primary">切换到此工作区</button></div></div></dialog>`)
const workspaceUi={path:'',parent:null}
function workspaceBaseName(path){return String(path||'').replace(/[\\/]+$/,'').split(/[\\/]/).filter(Boolean).pop()||path||''}
function openWorkspaceDialog(){const dialog=$('#workspace-dialog');if(!dialog.open)dialog.showModal();loadWorkspaceDir(state.workspace||'')}
async function loadWorkspaceDir(path){$('#workspace-error').textContent='';$('#workspace-list').innerHTML='<div class="workspace-empty">正在读取…</div>';try{const data=await api(`/api/fs/dirs?path=${encodeURIComponent(path||'')}`);workspaceUi.path=data.path||'';workspaceUi.parent=data.parent||null;renderWorkspaceDir(data)}catch(error){$('#workspace-list').innerHTML='';$('#workspace-error').textContent=error.message}}
function renderWorkspaceDir(data){const current=data.path||'';$('#workspace-current-path').textContent=current;$('#workspace-current-path').title=current;$('#workspace-up').disabled=!data.parent;const roots=$('#workspace-roots'),rootList=data.roots||[];roots.classList.toggle('hidden',rootList.length<=1);roots.innerHTML=rootList.map(root=>`<option value="${esc(root)}" ${root.toLowerCase()===current.toLowerCase()?'selected':''}>${esc(root)}</option>`).join('');$('#workspace-pick').textContent=current?`切换到此工作区：${workspaceBaseName(current)}`:'切换到此工作区';const dirs=(data.dirs||[]).filter(item=>!item.hidden);$('#workspace-list').innerHTML=dirs.length?dirs.map(item=>`<button type="button" class="workspace-row" data-ws-path="${esc(item.path)}"><span class="workspace-row-icon">${iconSvg('folder')}</span><span class="workspace-row-name">${esc(item.name)}</span><span class="workspace-row-enter">进入 ›</span></button>`).join(''):'<div class="workspace-empty">该目录下没有子文件夹</div>';document.querySelectorAll('.workspace-row').forEach(row=>row.onclick=()=>loadWorkspaceDir(row.dataset.wsPath));if(data.error)$('#workspace-error').textContent=data.error}
async function switchWorkspaceTo(path){const pick=$('#workspace-pick'),label=pick.textContent;pick.disabled=true;pick.textContent='正在切换…';try{const result=await api('/api/workspace/switch',{method:'POST',body:JSON.stringify({path})});$('#workspace-dialog').close();state.active=null;state.transcript=[];transcriptUi.session=null;transcriptUi.signature='';state.expandedSessions.clear();state.treeReady=false;await refresh();showRailStatus(result.message||'已切换工作区')}catch(error){$('#workspace-error').textContent=error.message}finally{pick.disabled=false;pick.textContent=label}}
$('#workspace-switch').onclick=openWorkspaceDialog
$('#workspace-dialog').onclick=event=>{if(event.target===$('#workspace-dialog'))$('#workspace-dialog').close()}
$('#workspace-close').onclick=()=>$('#workspace-dialog').close()
$('#workspace-up').onclick=()=>{if(workspaceUi.parent)loadWorkspaceDir(workspaceUi.parent)}
$('#workspace-roots').onchange=event=>{if(event.target.value)loadWorkspaceDir(event.target.value)}
$('#workspace-pick').onclick=()=>{if(workspaceUi.path)switchWorkspaceTo(workspaceUi.path)}
$('#prompt').onkeydown=e=>{if(e.key==='Enter'&&!e.shiftKey){e.preventDefault();$('#composer').requestSubmit()}}
document.querySelectorAll('.view').forEach(btn=>btn.onclick=()=>{document.querySelectorAll('.view').forEach(x=>x.classList.remove('active'));btn.classList.add('active');document.querySelectorAll('.view-panel').forEach(x=>x.classList.add('hidden'));$(`#${btn.dataset.view}-view`).classList.remove('hidden');if(btn.dataset.view==='map')queueMapLinks();if(btn.dataset.view==='board')renderBoard()})
window.addEventListener('resize',queueMapLinks)
const stream=new EventSource('/api/events');stream.addEventListener('agent_event',e=>{try{const event=JSON.parse(e.data);if(!state.active)state.active=event.sessionId;if(event.sessionId===state.active)addEvent(event);scheduleRefresh()}catch{}});stream.onopen=()=>{$('#connection').textContent='实时连接'};stream.onerror=()=>{$('#connection').textContent='连接重试中';$('#connection').classList.add('busy')}
refresh().catch(e=>{$('#connection').textContent='后端未连接';console.error(e)});setInterval(()=>refresh().catch(()=>{}),5000);setInterval(()=>{const session=state.sessions.find(item=>item.id===state.active);if(session?.running){transcriptUi.signature='';renderTranscript(session)}},1000)
