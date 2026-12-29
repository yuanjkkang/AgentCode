package com.agentcode.cli;

import com.agentcode.config.ConfigLoader;
import com.agentcode.mode.AgentMode;
import com.agentcode.web.AgentCodeWebServer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import picocli.CommandLine;

/**
 * 启动本地 Web UI，必要时打开应用壳浏览器窗口，并保持进程直到用户停止服务。
 *
 * <p>壳窗口在短暂宽限期后退出时，进程也会退出，这样关掉窗口就会停止 AgentCode。
 */
final class WebLauncher {
    private WebLauncher() {
    }

    static void start(
            Path cwd,
            ConfigLoader.CliOverrides overrides,
            boolean mock,
            int webPort,
            boolean clientExit,
            CommandLine commandLine
    ) {
        start(cwd, overrides, mock, webPort, clientExit, commandLine, null);
    }

    static void start(
            Path cwd,
            ConfigLoader.CliOverrides overrides,
            boolean mock,
            int webPort,
            boolean clientExit,
            CommandLine commandLine,
            AgentMode startupMode
    ) {
        AgentCodeWebServer.WorkspaceFactory workspaceFactory = workspace -> {
            RuntimeAssembler.AssembledRuntime assembled = RuntimeAssembler.assemble(workspace, overrides, mock);
            return new AgentCodeWebServer.Workspace(
                    assembled.cwd(), assembled.config(), assembled.tools(), assembled.model(),
                    assembled.permissions(), assembled.checkpointService(),
                    assembled.promptAssembler(), assembled.repoMapService(), assembled.mcpCatalog(),
                    assembled.symbolIndexService());
        };
        try (AgentCodeWebServer webServer = new AgentCodeWebServer(workspaceFactory.create(cwd), workspaceFactory)) {
            webServer.applyMockFlag(mock);
            webServer.applyStartupMode(startupMode);
            int port = webServer.start(webPort);
            String webUrl = "http://127.0.0.1:" + port + "/";
            System.out.println("AgentCode Web UI: " + webUrl);
            Process shell = openAppShell(webUrl);
            if (clientExit || shell != null) webServer.enableClientExit();
            watchShellExit(shell);
            System.out.println("Press Ctrl+C to stop.");
            try {
                new java.util.concurrent.CountDownLatch(1).await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        } catch (Exception error) {
            throw new CommandLine.ExecutionException(commandLine, "Web UI failed: " + error.getMessage(), error);
        }
    }

    private static void watchShellExit(Process shell) {
        if (shell == null) return;
        Thread watcher = new Thread(() -> {
            long startedAt = System.currentTimeMillis();
            try {
                shell.waitFor();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            if (System.currentTimeMillis() - startedAt < 3000) return;
            System.out.println("AgentCode 客户端窗口已关闭，正在退出…");
            System.exit(0);
        }, "agentcode-shell-watcher");
        watcher.setDaemon(true);
        watcher.start();
    }

    private static Process openAppShell(String url) {
        if (java.awt.GraphicsEnvironment.isHeadless()) return null;
        Path browser = chromiumExecutable();
        if (browser == null) {
            openBrowser(url);
            return null;
        }
        try {
            Path profile = com.agentcode.config.RuntimeConfig.homeDir().resolve("shell-profile");
            Files.createDirectories(profile);
            List<String> command = new ArrayList<>();
            command.add(browser.toString());
            command.add("--app=" + url);
            command.add("--user-data-dir=" + profile);
            command.add("--no-first-run");
            command.add("--no-default-browser-check");
            command.add("--window-size=1440,900");
            return new ProcessBuilder(command).start();
        } catch (Exception ignored) {
            openBrowser(url);
            return null;
        }
    }

    private static Path chromiumExecutable() {
        String os = System.getProperty("os.name", "").toLowerCase();
        List<String> candidates = new ArrayList<>();
        if (os.contains("win")) {
            String programFiles = System.getenv("ProgramFiles");
            String programFilesX86 = System.getenv("ProgramFiles(x86)");
            String localAppData = System.getenv("LOCALAPPDATA");
            if (programFilesX86 != null) candidates.add(programFilesX86 + "\\Microsoft\\Edge\\Application\\msedge.exe");
            if (programFiles != null) candidates.add(programFiles + "\\Microsoft\\Edge\\Application\\msedge.exe");
            if (programFiles != null) candidates.add(programFiles + "\\Google\\Chrome\\Application\\chrome.exe");
            if (programFilesX86 != null) candidates.add(programFilesX86 + "\\Google\\Chrome\\Application\\chrome.exe");
            if (localAppData != null) candidates.add(localAppData + "\\Google\\Chrome\\Application\\chrome.exe");
        } else if (os.contains("mac")) {
            candidates.add("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");
            candidates.add("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge");
        } else {
            candidates.add("/usr/bin/google-chrome");
            candidates.add("/usr/bin/microsoft-edge");
            candidates.add("/usr/bin/chromium");
            candidates.add("/usr/bin/chromium-browser");
        }
        for (String candidate : candidates) {
            Path path = Path.of(candidate);
            if (Files.isRegularFile(path)) return path;
        }
        return null;
    }

    private static void openBrowser(String url) {
        try {
            if (!java.awt.Desktop.isDesktopSupported()) return;
            java.awt.Desktop desktop = java.awt.Desktop.getDesktop();
            if (desktop.isSupported(java.awt.Desktop.Action.BROWSE)) {
                desktop.browse(java.net.URI.create(url));
            }
        } catch (Exception ignored) {
            // 桌面浏览器不可用时，地址仍会打印在标准输出。
        }
    }
}
