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

Transports: STDIO (default, for Claude Desktop) and Streamable HTTP with a bearer token
(for running in a container, e.g. for Claude Code in the home network).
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
| `MCP_TRANSPORT` | no | `stdio` (default) or `http` |
| `MCP_PORT` | no | HTTP port, default `8765` |
| `MCP_BIND_ADDRESS` | no | Address the HTTP server listens on, default `0.0.0.0` (all interfaces) |
| `MCP_AUTH_TOKEN` | for `http` | Bearer token clients must send; at least 32 characters |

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

## Running over HTTP

With `MCP_TRANSPORT=http` the server listens on `http://<host>:<MCP_PORT>`:

| Path | Token | Purpose |
|---|---|---|
| `/mcp` | required | MCP endpoint (Streamable HTTP) |
| `/health` | no | Returns `ok` while the server runs; for health checks, reveals no data |

- Clients must send `Authorization: Bearer <MCP_AUTH_TOKEN>`; otherwise the server answers 401.
- Requests carrying an `Origin` header are rejected with 403. MCP clients do not send one,
  browsers do, so web pages in the network cannot talk to the server.
- The token is never written to the log.

Generate a token (64 hex characters from a cryptographically secure random generator),
e.g. in PowerShell:

```powershell
$bytes = New-Object byte[] 32; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes); -join ($bytes | ForEach-Object { '{0:x2}' -f $_ })
```

or on Linux/macOS: `openssl rand -hex 32`.

Start locally for a test:

```powershell
$env:MCP_TRANSPORT = "http"; $env:MCP_AUTH_TOKEN = "<token>"; $env:HISTORIAN_URL = "http://<historian-host>:<port>"
java -jar target\ccu-historian-mcp-<version>-all.jar
```

### Running in a container

The `Dockerfile` builds the JAR with Maven (`maven:3.9-eclipse-temurin-25`, tests included)
and runs it on `eclipse-temurin:25-jre` in HTTP mode, as an unprivileged user. Nothing about
the Historian or the token is part of the image; everything is passed at runtime:

```powershell
docker build --platform linux/amd64 -t ccu-historian-mcp .
docker run -d --name ccu-historian-mcp -p 8765:8765 -e HISTORIAN_URL=http://<historian-host>:<port> -e MCP_AUTH_TOKEN=<token> ccu-historian-mcp
```

- The image sets `MCP_TRANSPORT=http`, `MCP_PORT=8765` and `MCP_BIND_ADDRESS=0.0.0.0`.
- The build uses a BuildKit cache mount for the Maven repository (BuildKit is the default
  since Docker 23).
- Health check: the runtime image contains neither curl nor wget, so `HEALTHCHECK` runs the
  small class `HealthCheck` from the JAR, which calls `/health` inside the container.
- If the Historian uses a certificate from your own CA, the base image can add it:
  mount it to `/certificates/<name>.crt` and set `USE_SYSTEM_CA_CERTS=1`
  (see the [eclipse-temurin image](https://hub.docker.com/_/eclipse-temurin)).

Released images are published as `ghcr.io/clausfriedrich/ccu-historian-mcp:<version>`
(and `:latest`), see [Releases](#releases).

## Releases

The workflow `.github/workflows/build.yml` runs the tests and builds the container image for
every push to `main` and every pull request; the image is not published then.

A tag `v<version>` that matches the version in `pom.xml` creates a release:

1. Set the version in `pom.xml` to the release version (e.g. `0.2.0`, without `-SNAPSHOT`), commit.
2. `git tag -a v0.2.0 -m "Release 0.2.0"` and `git push origin main v0.2.0`.
3. The workflow pushes the image to `ghcr.io` (tags `0.2.0`, `0.2`, `latest`, `sha-<commit>`)
   and creates a GitHub release with `ccu-historian-mcp-0.2.0-all.jar`.
4. Set the next development version (e.g. `0.3.0-SNAPSHOT`) and commit.

If the tag does not match the version in `pom.xml`, the workflow fails before anything is published.

### Using it with Claude Code

According to the [Claude Code MCP documentation](https://code.claude.com/docs/en/mcp.md),
an HTTP server with a bearer token is added like this:

```powershell
claude mcp add --transport http ccu-historian http://<host>:8765/mcp --header "Authorization: Bearer <token>" --scope user
```

Alternatively in a `.mcp.json`, where `${VAR}` is expanded, so the token stays out of the file:

```json
{
  "mcpServers": {
    "ccu-historian": {
      "type": "http",
      "url": "http://<host>:8765/mcp",
      "headers": { "Authorization": "Bearer ${CCU_HISTORIAN_TOKEN}" }
    }
  }
}
```

Notes:

- Prefer the `user` or `local` scope. A project-scoped `.mcp.json` is meant to be committed;
  do not commit one with your home network address to a public repository.
- The documentation examples all use `https://`, but a plain `http://` URL works as well:
  verified with Claude Code in the Claude desktop app (December 2026), using a `local`-scope
  entry with `"Authorization": "Bearer ${CCU_HISTORIAN_TOKEN}"` and the token set as a user
  environment variable. Claude Code expands such variables only for processes started after
  they were set, so restart the app after setting it.
- After adding or changing an entry, reconnect the server via `/mcp` (or start a new session).

## Structure

```
de.clausfriedrich.ccuhistorianmcp
├── CcuHistorianMcpServer      startup, transport selection, tool registration
├── ServerConfig               MCP_TRANSPORT, MCP_PORT, MCP_BIND_ADDRESS, MCP_AUTH_TOKEN
├── http                       HTTP transport (embedded Jetty)
│   ├── HttpTransportServer    Jetty setup, /mcp and /health
│   ├── BearerTokenFilter      token check for /mcp
│   ├── HealthServlet          /health
│   └── HealthCheck            container health check, calls /health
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
