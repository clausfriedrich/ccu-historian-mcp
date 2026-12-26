# ccu-historian-mcp

MCP server that lets Claude analyse the HomeMatic data archived by the
[CCU-Historian](https://github.com/mdzio/ccu-historian).

**Read-only.** The server uses only reading methods of the Historian's JSON-RPC interface
(`getDataPoint`, `getValue`, `getTimeSeriesRaw`, `getTimeSeries`). Writing methods, `executeScript`
and `calculateTimeSeries` (code executed on the Historian) are deliberately not used:
this server never switches or writes anything.

## Tools

| Tool | Purpose |
|---|---|
| `search_datapoints` | Find data points by name, room, function, device; optionally with the latest value |
| `list_rooms_and_functions` | All rooms and functions with the number of data points |
| `get_latest_values` | Latest value with timestamp and age, up to 20 data points |
| `get_statistics` | Min/max with time, time-weighted mean, first/last value, count; whole range or per interval |
| `get_timeseries` | Raw values (timestamp, value, state) of one data point, limited |
| `get_state_durations` | Duration and number of changes per state for BOOL/ENUM/ALARM (runtimes) |
| `get_counter_delta` | Consumption from meter readings per interval, with overflow and reset detection |
| `get_datapoint_details` | All metadata, latest value, number of values in a range |

The evaluations are computed by the server from the raw values, so that Claude does not have
to load large amounts of data. Rules common to all tools:

- **Times:** ISO 8601 with offset (`2026-12-04T22:00:00+01:00`), a date (`2026-12-04`),
  `now`, `today`, `yesterday`, `tomorrow`, relative to now (`-30m`, `-12h`, `-7d`, `-2w`) or
  relative to a day in local clock time (`yesterday+18h`, `today+8h`). The end defaults to now
  and is capped at now; only calls that ask exclusively for
  [virtual data points](#virtual-data-points) may reach up to 10 years ahead. At most
  366 days per call by default. Every response states the resolved range with offset.
- **Intervals:** `15m`, `1h`, `1d`, `1w`, `1mo`. Days start at local midnight in
  Europe/Berlin and have 23 or 25 hours on clock changes; weeks start on Monday.
  The first and last interval are cut to the range.
- **Limits:** at most 20 IDs per call, 1000 intervals per call, 5000 values from
  `get_timeseries` (default 500), 2,000,000 raw values read per call. Raw values are requested
  from the Historian in pieces of 7 days.
- **Errors** are returned as tool results with `isError`, so that Claude sees the message:
  unknown ID, range without values (with the last value), tool does not fit the data type.
  With several IDs, a failing ID gets an `error` field and the others are still evaluated.

### How the figures are computed

- **Mean:** time-weighted. `continuous=true` (e.g. temperature): straight lines between
  neighbouring values, from the first to the last value in the interval. `continuous=false`
  (e.g. switch, level steps): each value holds until the next, the last until the end of the
  interval. Only values inside the interval are used, nothing is interpolated; an interval
  without values has `count` 0.
- **State durations:** the state at the begin is the last value before it (Historian
  `getTimeSeries`, which holds the previous value). Without one, the time until the first
  value is reported as `unknownSeconds`. Time after now is not counted (except for virtual
  data points, which may be computed ahead).
- **Counter delta:** the increase between two readings counts for the interval of the later
  one; the reference is the last reading up to 31 days before the begin. A drop to less than
  half is an overflow (previous value at least 90 % of the attribute `maximum`) or otherwise a
  reset to 0; smaller drops are ignored as glitches.
- **`historyDisabled`** only switches off recording: the Historian drops new values, older
  values stay readable. The Historian also sets it itself when a data point disappears from
  the CCU. Tools report it as a hint, not as an error.

### Virtual data points

Besides the archived data points, the server can offer data points that it computes itself.
They have negative IDs, the interface `Computed`, carry `"computed": true` in the results and
are found by `search_datapoints` like any other. The tools evaluate them like archived ones.
They are defined in a JSON file named by `VIRTUAL_DATAPOINTS_FILE`; without it there are none.
So far there are astronomy calculations for a location, based on
[commons-suncalc](https://shredzone.org/maven/commons-suncalc/) (accuracy about one minute):

| `calculation` | Type | Values |
|---|---|---|
| `sunAbove` with `angle` | BOOL | 1 while the sun is above the angle. `visual`: sunrise/sunset (upper edge, with refraction); `civil` (-6°), `nautical` (-12°), `astronomical` (-18°): begin of dawn/end of dusk; or a number of degrees (centre of the sun) |
| `goldenHour` | BOOL | 1 while the sun is between -4° and +6° |
| `blueHour` | BOOL | 1 while the sun is between -8° and -4° |
| `moonAbove` | BOOL | 1 while the moon is above the horizon (upper edge, with refraction) |
| `sunAltitude`, `moonAltitude` | FLOAT, ° | Altitude of the centre, with refraction; negative below the horizon |
| `sunAzimuth`, `moonAzimuth` | FLOAT, ° | Direction: 0 north, 90 east, 180 south, 270 west |
| `moonIllumination` | FLOAT, % | Illuminated fraction: 0 new moon, 100 full moon |

- **States (BOOL)** consist only of their changes, like a switch in the archive: the values
  of `get_timeseries` are the rise and set times, `get_state_durations` gives the day length,
  `get_latest_values` the current state and since when it holds. Days without a change (no
  astronomical night around midsummer in most of Germany, days without moonrise or moonset)
  simply have no value. Changes are computed per UTC day, so a result does not depend on how a
  range is split.
- **Measured values (FLOAT)** have one value every 5 minutes, at full 5 minutes. The maximum
  of `sunAltitude` in a day gives the highest position of the sun with its time. A mean of an
  azimuth across north (360° to 0°) is not meaningful.
- **Future:** ranges may reach up to 10 years ahead if a call asks only for virtual data
  points; mixed calls are capped at now. The [longest range per call](#limits-against-overload)
  applies to them as well. `get_counter_delta` rejects virtual data points.

File format (an example is in [`examples/virtual-datapoints.example.json`](examples/virtual-datapoints.example.json)):

```json
{
  "location": { "latitude": 52.52, "longitude": 13.40, "elevation": 35 },
  "virtualDataPoints": [
    { "id": -1, "name": "Sun above horizon", "category": "Astronomy", "calculation": "sunAbove", "angle": "visual" },
    { "id": -2, "name": "Civil twilight", "category": "Astronomy", "calculation": "sunAbove", "angle": "civil" },
    { "id": -3, "name": "Moon above horizon", "category": "Astronomy", "calculation": "moonAbove" },
    { "id": -4, "name": "Sun altitude", "category": "Astronomy", "calculation": "sunAltitude" }
  ]
}
```

- `location`: `latitude` (-90 to 90, north positive), `longitude` (-180 to 180, east
  positive), optional `elevation` in metres above sea level (default 0; small effect on the
  visual sunrise/sunset and the moon). The coordinates are never written to the log.
- Per data point: `id` (negative, unique), `name` (display name), optional `category` (shown
  as function, so `search_datapoints` and `list_rooms_and_functions` find it there), optional
  `room`, `calculation`, and `angle` only for `sunAbove`. Choose names in the language you ask
  in, because the search compares names.
- The file is checked completely at start; errors (unknown field, missing value, ID used
  twice, ...) stop the server with a message naming the entry. A data point in the Historian
  with the same ID as a virtual one is reported as an error.
- Changes to the file take effect after a restart.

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
| `MCP_MAX_RANGE_DAYS` | no | Longest time range per call in days, default `366` (1 to 36500) |
| `MCP_MAX_CONCURRENT_CALLS` | no | Tool calls that run at the same time, default `2` (1 to 100) |
| `MCP_MAX_CALL_SECONDS` | no | Longest duration of a tool call in seconds, default `60` (1 to 3600) |
| `MCP_MAX_REQUESTS_PER_MINUTE` | no | HTTP requests to `/mcp` per minute, default `60` (1 to 10000) |
| `VIRTUAL_DATAPOINTS_FILE` | no | Path of the JSON file with the [virtual data points](#virtual-data-points) |

If the Historian runs behind a reverse proxy that redirects `http://` to `https://`,
set `HISTORIAN_URL` to the `https://` address directly. The server deliberately does not
follow redirects and reports the target instead.

### Limits against overload

The four `MCP_MAX_...` variables protect the server and the Historian. The default values are
estimates; adjust them if they get in the way.

- **Range:** a longer range is rejected with a message that asks for several calls. Days are
  calendar days in local time. This also applies to virtual data points.
- **Concurrent calls:** further calls wait for a free slot, in order of arrival.
- **Duration:** includes the waiting time. A call that takes longer is stopped with an error;
  there are no partial results.
- **Requests per minute** (HTTP only): counts every HTTP request with the right token in any
  period of 60 seconds, i.e. also the ones that open a session, not only tool calls. Further
  requests get 429 with `Retry-After`. The limit applies to all clients together, because behind
  a tunnel or reverse proxy they can all come from the same address. Requests without the right
  token have a limit of their own of the same size, so they cannot use up that of the real clients.

A flood of requests still uses the network connection; stopping that is the job of the tunnel or
reverse proxy in front of the server.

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
- Too many requests per minute are answered with 429, see [Limits against overload](#limits-against-overload).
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
- Virtual data points: mount the folder with the file read-only and point the variable at
  it, e.g. `-v /volume1/docker/ccu-historian-mcp:/config:ro -e VIRTUAL_DATAPOINTS_FILE=/config/virtual-datapoints.json`.
  The server runs as user ID 10001 in the container, so the file must be readable for it
  (e.g. readable for everyone).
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
│   ├── RateLimitFilter        requests per minute for /mcp
│   ├── HealthServlet          /health
│   └── HealthCheck            container health check, calls /health
├── limits                     protection against overload
│   ├── Limits                 environment variables MCP_MAX_...
│   ├── CallLimiter            concurrent tool calls and their duration
│   ├── CallLimits             range and remaining time of the running call
│   └── RateLimiter            requests per minute
├── historian                  access to the Historian, no MCP dependencies
│   ├── HistorianConfig        environment variables
│   ├── HistorianReader        read operations used by the tools
│   ├── HistorianClient        JSON-RPC over the JDK HttpClient
│   ├── DataPoint, Sample      data model
│   └── DataPointSearch        search filter logic
├── virtual                    virtual data points, computed by the server
│   ├── VirtualConfig          VIRTUAL_DATAPOINTS_FILE, file format and checks
│   ├── VirtualHistorian       adds them in front of the Historian (a HistorianReader)
│   ├── VirtualDataPoint       description and values of one virtual data point
│   ├── Calculation            the available calculations
│   └── Astronomy              sun and moon via commons-suncalc
├── analysis                   pure computation, no network, no MCP
│   ├── TimeSpec, TimeRange    time specifications, Europe/Berlin
│   ├── IntervalSpec           intervals in local time
│   ├── Statistics             min/max/mean/first/last/count
│   ├── StateDurations         durations and changes per state
│   └── CounterDelta           consumption with overflow/reset
└── tools                      thin MCP layer, one class per tool, ToolSupport for shared parts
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
- `getValue` with a list of IDs (`"params":[["30","31"]]`) returns one
  `{"timestamp","value","state"}` per ID. A data point without any value makes the whole call
  fail; the server then asks for each ID on its own.
- `getTimeSeriesRaw` returns `{"timestamps":[..],"values":[..],"states":[..]}` for
  `begin <= t < end` without interpolation. Text data points return strings.
- `getTimeSeries` for the range `[t, t+1 ms]` returns the last value at or before `t` with
  timestamp `t` for discrete data points (used for the state at the begin of a range).
- The state is normally 2 ("quality not supported"); 8 is added to the first value of each
  data point after the Historian was started.
- The Historian stores no texts for ENUM values, and the JSON-RPC interface offers neither the
  total number of values nor the time of the first value.
- `calculateTimeSeries` exists, but is not used: its `minimum`/`maximum` return the interval
  begin instead of the time of the extreme value, `maximum()` starts at `Double.MIN_VALUE`
  (wrong for all-negative values), intervals use the time zone of the Historian host, and the
  expression is executed as Groovy code on the Historian.

## License

MIT, see [LICENSE](LICENSE).
