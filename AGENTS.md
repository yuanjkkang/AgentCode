
## AgentCode Memory

- 项目根目录下的 src 文件夹是 AgentCode 的本体（self）。日常 AI Agent 运行时不得修改 src。开发/实现新功能时允许修改，完成后恢复保护规则。
- 开发必须遵循 `instruction/design-standards.md`。实现中发现规范有问题，先优化该规范并记录，再继续改代码。
- 每一个产品需求迭代必须同时具备产品设计文档和技术设计文档，确认后才能开发。
- 设计评审按必须改、应该改、可后补分类。产品设计评审站在高级产品经理角度，结合用户体验。评审发现问题后直接改文档并复评；若仍有必须改或应该改，继续修订并再评，直到清零。不要改完就停，等用户再说一次 review。
- 用户确认产品设计后，先把该文档标成正式稿，再写技术设计。技术设计确认前不得开工。
- 用户确认技术设计后，先把该文档标成正式稿，再按实现顺序开工。
- 本项目产品迭代先读 `.cursor/skills/design-driven-delivery/SKILL.md`。
- 改 Coding Agent 运行时再读 `.cursor/skills/coding-agent-runtime/SKILL.md`。
- 文档中能用图说明的必须用图，优先流程图或时序图。
- 真实 Token 和密钥不得写入仓库。安全问题按 `SECURITY.md` 处理。
