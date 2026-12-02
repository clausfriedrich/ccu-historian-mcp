# ccu-historian-mcp

MCP server that lets Claude analyse the HomeMatic data archived by the
[CCU-Historian](https://github.com/mdzio/ccu-historian).

**Read-only.** The server uses only reading methods of the Historian's JSON-RPC interface.
`setValue` and `executeScript` are deliberately not offered: this server never switches anything.

## Status

| Tool | Purpose | Status |
|---|---|---|
| `search_datapoints` | Find data points by name, room, function, device | done |
| Time series | Values of a data point over a period, condensed | planned |
| Statistics | Minimum/maximum/mean/sum per day/week/month | planned |
| Thresholds | Time above/below a limit, switching frequency | planned |
| Status | Last value, data gaps, sensors without data | planned |

Transport: STDIO (for Claude Desktop). HTTP for running in Docker will follow.
Protocol: the older generation of the MCP Java SDK 2.2.0 ("legacy", specification 2024-11-05 to 2025-11-25).

## Requirements

- Java 25 (JDK), Maven 3.9 or newer
- A reachable CCU-Historian (tested against version 4.1.2)

## Build

```powershell
mvn clean verify
```

Result: `target/ccu-historian-mcp-<version>-all.jar`, a JAR with all dependencies.

## Configuration

Environment variables only, so that no addresses or keys end up in the repository:

| Variable | Required | Meaning |
|---|---|---|
| `HISTORIAN_URL` | yes | Base URL of the Historian, e.g. `http://192.168.1.10:8082` (without `/query/...`) |
| `HISTORIAN_API_KEY` | no | Only needed if `webServer.apiKeys` is set in the Historian |

If the Historian runs behind a reverse proxy that redirects `http://` to `https://`,
set `HISTORIAN_URL` to the `https://` address directly. The server deliberately does not
follow redirects and reports the target instead.

## Using it with Claude Desktop

Add an entry to `claude_desktop_config.json` (adjust paths and address). Where the file is
located depends on the installation: traditionally in `%APPDATA%\Claude\`, in newer Windows
installations in `%LOCALAPPDATA%\Claude-Data\<package name>\`. If `%APPDATA%\Claude\` only
contains a file named `.user-data-left…`, the second location applies. Claude Desktop writes
to this file itself; make a backup before editing and do not remove existing content.

```json
{
  "mcpServers": {
    "ccu-historian": {
      "command": "C:\\Program Files\\Eclipse Adoptium\\jdk-25.0.3.9-hotspot\\bin\\java.exe",
      "args": [
        "-Djdk.net.unixdomain.tmpdir=C:\\Windows\\Temp",
        "-jar",
        "C:\\path\\to\\ccu-historian-mcp\\target\\ccu-historian-mcp-0.1.0-all.jar"
      ],
      "env": {
        "HISTORIAN_URL": "http://<historian-host>:<port>"
      }
    }
  }
}
```

Claude Desktop reads this file only at startup: restart it after changes.

Notes:

- **Full path to Java 25.** If an older Java (e.g. Java 8) is on the `PATH`, the server will
  not start otherwise (`UnsupportedClassVersionError`).
- **`-Djdk.net.unixdomain.tmpdir`**: on Windows, Java internally uses a Unix domain socket in
  the temp directory (for the HTTP client). On at least one machine this failed in the user
  temp directory with `Unable to establish loopback connection`; it worked with another folder.
  The setting does no harm.
- Server messages (stderr) end up in the MCP log of Claude Desktop. stdout is reserved for the
  MCP protocol.
- If the entry points to the JAR in `target\`, the running server keeps it locked on Windows:
  `mvn clean` fails while Claude Desktop is running. Either quit Claude Desktop first or copy
  the JAR to a fixed location and point the entry there.

## Structure

```
de.clausfriedrich.ccuhistorianmcp
├── CcuHistorianMcpServer      startup, STDIO transport, tool registration
├── historian                  access to the Historian, no MCP dependencies
│   ├── HistorianConfig        environment variables
│   ├── HistorianClient        JSON-RPC over the JDK HttpClient
│   ├── DataPoint              data model of getDataPoint
│   └── DataPointSearch        search filter logic
└── tools                      thin MCP layer
    └── SearchDataPointsTool
```

## CCU-Historian interface

Source: [manual, section on the JSON-RPC interface](https://github.com/mdzio/ccu-historian/wiki#json-rpc-schnittstelle) (German).

- Endpoint: `<HISTORIAN_URL>/query/jsonrpc.gy`, API key as URL parameter `k`
- Request via POST, `Content-Type: application/json`: `{"id":1,"method":"getDataPoint","params":[]}`
- Response: `{"id":..,"result":..}` or `{"id":..,"error":{"code":..,"message":..}}`
- Timestamps: milliseconds since 1970-01-01 UTC

### Verified against version 4.1.2 (beyond the documentation)

- `getDataPoint` with `"params":[]` returns all data points. Without `params`, the Historian
  responds with `-32600 Request object invalid`.
- `attributes.room` and `attributes.function` exist (not in the documentation), as text or
  `null`. Several functions are comma-separated in one text, e.g. `"Batterie betrieben, Umwelt"`.
  Many data points have no room.
- `minimum`/`maximum` are numbers or `null`, 0.0/1.0 for `BOOL`.
- Umlauts arrive as JSON escapes (`\u00fc`), independent of the character encoding.
- Besides `attributes.displayName` (e.g. `Arbeitszimmer`) there is a top-level `displayName`
  (e.g. `Arbeitszimmer.STATE`); the server uses the one from `attributes`.

## License

MIT, see [LICENSE](LICENSE).
