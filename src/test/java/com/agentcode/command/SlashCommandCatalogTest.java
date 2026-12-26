package com.agentcode.command;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlashCommandCatalogTest {
  @Test
  void sharedCommandsKeepTheSameUsageAndDescriptionOnCliAndTui() {
    Set<String> cli = usages(SlashCommandCatalog.cliHelpCommands());
    Set<String> tui = usages(SlashCommandCatalog.tuiHelpCommands());

    for (SlashCommand command : SlashCommandCatalog.sharedCommands()) {
      assertTrue(cli.contains(command.usage()), "CLI help missing shared command " + command.usage());
      assertTrue(tui.contains(command.usage()), "TUI help missing shared command " + command.usage());
      assertEquals(command.description(), descriptionOf(SlashCommandCatalog.cliHelpCommands(), command.usage()));
      assertEquals(command.description(), descriptionOf(SlashCommandCatalog.tuiHelpCommands(), command.usage()));
    }
  }

  @Test
  void cliHelpIncludesProjectsAndOmitsTuiOnlyShortcuts() {
    String help = SlashCommandCatalog.cliHelpText();

    assertTrue(help.contains("/projects"));
    assertTrue(help.contains("/help"));
    assertTrue(help.contains("/compact"));
    assertTrue(help.contains("/exit"));
    assertFalse(help.contains("/ls"));
    assertFalse(help.contains("/progress"));
  }

  @Test
  void tuiMenuIncludesLocalShortcutsAndOmitsCliOnlyProjects() {
    List<String> menu = SlashCommandCatalog.tuiMenuCommands().stream().map(SlashCommand::usage).toList();

    assertTrue(menu.contains("/ls [path]"));
    assertTrue(menu.contains("/progress"));
    assertTrue(menu.contains("/help"));
    assertFalse(menu.contains("/projects"));
  }

  @Test
  void tuiHelpTextIsGeneratedFromTheSameCatalog() {
    String help = SlashCommandCatalog.tuiHelpText();

    assertTrue(help.contains("/help"));
    assertTrue(help.contains("/ls [path]"));
    assertTrue(help.contains("/compact"));
    assertFalse(help.contains("/projects"));
  }

  private static Set<String> usages(List<SlashCommand> commands) {
    return commands.stream().map(SlashCommand::usage).collect(Collectors.toSet());
  }

  private static String descriptionOf(List<SlashCommand> commands, String usage) {
    return commands.stream()
        .filter(command -> command.usage().equals(usage))
        .findFirst()
        .orElseThrow()
        .description();
  }
}
