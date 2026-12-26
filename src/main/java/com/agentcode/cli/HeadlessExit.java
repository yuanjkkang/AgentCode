package com.agentcode.cli;

/** 无头任务对外退出码。交互启动成功仍返回 0。 */
enum HeadlessExit {
  OK(0),
  RUNTIME(1),
  USAGE(2);

  private final int code;

  HeadlessExit(int code) {
    this.code = code;
  }

  int code() {
    return code;
  }
}
