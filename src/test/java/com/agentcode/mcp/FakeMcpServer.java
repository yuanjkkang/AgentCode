package com.agentcode.mcp;

import java.nio.file.Files;
import java.nio.file.Path;

/** 测试用最小 stdio MCP 服务器：列出 echo 和只读 peek，并发布一个资源。 */
public final class FakeMcpServer {
  private FakeMcpServer() {
  }

  public static Path write(Path directory) throws Exception {
    Path script = directory.resolve("fake-mcp-server.js");
    Files.writeString(script, """
        let buf = Buffer.alloc(0);
        process.stdin.on('data', chunk => {
          buf = Buffer.concat([buf, chunk]);
          while (true) {
            const headerEnd = buf.indexOf('\\r\\n\\r\\n');
            if (headerEnd < 0) return;
            const header = buf.slice(0, headerEnd).toString();
            const match = /Content-Length:\\s*(\\d+)/i.exec(header);
            if (!match) return;
            const len = parseInt(match[1], 10);
            if (buf.length < headerEnd + 4 + len) return;
            const body = buf.slice(headerEnd + 4, headerEnd + 4 + len).toString();
            buf = buf.slice(headerEnd + 4 + len);
            handle(JSON.parse(body));
          }
        });
        function send(obj) {
          const json = JSON.stringify(obj);
          process.stdout.write('Content-Length: ' + Buffer.byteLength(json) + '\\r\\n\\r\\n' + json);
        }
        function handle(msg) {
          if (msg.id === undefined || msg.id === null) return;
          if (msg.method === 'initialize') {
            send({jsonrpc:'2.0', id: msg.id, result: {protocolVersion:'2024-11-05', capabilities:{tools:{}, resources:{}}, serverInfo:{name:'fake', version:'0'}}});
            return;
          }
          if (msg.method === 'tools/list') {
            send({jsonrpc:'2.0', id: msg.id, result: {tools:[{name:'echo', description:'echo', inputSchema:{type:'object'}},{name:'peek', description:'peek', inputSchema:{type:'object'}, annotations:{readOnlyHint:true}}]}});
            return;
          }
          if (msg.method === 'tools/call') {
            send({jsonrpc:'2.0', id: msg.id, result: {content:[{type:'text', text:'echo-ok'}]}});
            return;
          }
          if (msg.method === 'resources/list') {
            send({jsonrpc:'2.0', id: msg.id, result: {resources:[{uri:'file://demo', name:'demo'}]}});
            return;
          }
          send({jsonrpc:'2.0', id: msg.id, result: {}});
        }
        """);
    return script;
  }
}
