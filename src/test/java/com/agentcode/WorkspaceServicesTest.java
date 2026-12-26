package com.agentcode;

import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.WorkspaceServices;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceServicesTest {
  @Test
  void createDefaultProvidesCheckpointService() {
    WorkspaceServices services = WorkspaceServices.createDefault();

    assertNotNull(services.checkpointService());
    assertNotNull(services.gitQueryService());
  }

  @Test
  void defaultToolsCreateWithServicesStillRegistersCheckpointTools() {
    var tools = DefaultTools.create(WorkspaceServices.createDefault());

    assertTrue(tools.list().stream().anyMatch(tool -> "checkpoint_list".equals(tool.name())));
    assertTrue(tools.list().stream().anyMatch(tool -> "checkpoint_restore".equals(tool.name())));
    assertTrue(tools.list().stream().anyMatch(tool -> "glob_files".equals(tool.name())));
    assertTrue(tools.list().stream().anyMatch(tool -> "git_status".equals(tool.name())));
    assertTrue(tools.list().stream().anyMatch(tool -> "git_diff".equals(tool.name())));
    assertTrue(tools.list().stream().anyMatch(tool -> "git_log".equals(tool.name())));
  }
}
