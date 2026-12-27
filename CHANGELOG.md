# Changelog

## Unreleased

- 产品更名为 AgentCode。命令、包名、用户目录、项目目录、忽略文件和环境变量改为 `agentcode`、`com.agentcode`、`~/.agentcode`、`.agentcode/`、`.agentcodeignore` 和 `AGENTCODE_*`。旧命令、旧目录和旧环境变量不再读取。
- 旧名字不再提示，也不再兼容路径改写、旧检查点和旧分支管理。残留 `.codeauto` 按普通目录处理，`.gitignore` 继续忽略其中的本地配置和 Token。Web 删除绑定了旧隔离工作区的会话时，只删除会话记录，并提示用 Git 清理旧工作区。
- 会话增加 `agent_mode` 事件，用来保存当前模式。旧会话没有该事件时，恢复为改前询问。已过期的本轮允许编辑不会被恢复回来。
- 计划模式新增 `present_plan`。只有提交计划后才打开确认界面；确认执行后本轮继续。无交互时视为停止，保持计划模式。
- 默认启用 `.agentcodeignore` 和敏感文件拒绝。`.env` 不能读取、搜索或在 Diff 中展示内容；`.env.example` 仍可读。忽略文件无法解析时，阅读、搜索、改文件和 Git 展示失败关闭。`.npmrc`、`.pypirc`、`.netrc` 在未发现认证字段时，可经本次同意后读取一次。
- macOS 上命令默认经 Seatbelt 隔离：可写当前工作区和本次临时目录，默认关闭出网，沙箱内不能读取 `.env` 和 `*.pem`。`npm install` 等已知联网命令会先询问网络。其他系统标明未隔离。
