package de.clausfriedrich.ccuhistorianmcp;

import java.time.Clock;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianClient;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianConfig;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianReader;
import de.clausfriedrich.ccuhistorianmcp.http.HttpTransportServer;
import de.clausfriedrich.ccuhistorianmcp.limits.CallLimiter;
import de.clausfriedrich.ccuhistorianmcp.limits.Limits;
import de.clausfriedrich.ccuhistorianmcp.tools.GetCounterDeltaTool;
import de.clausfriedrich.ccuhistorianmcp.tools.GetDataPointDetailsTool;
import de.clausfriedrich.ccuhistorianmcp.tools.GetLatestValuesTool;
import de.clausfriedrich.ccuhistorianmcp.tools.GetStateDurationsTool;
import de.clausfriedrich.ccuhistorianmcp.tools.GetStatisticsTool;
import de.clausfriedrich.ccuhistorianmcp.tools.GetTimeSeriesTool;
import de.clausfriedrich.ccuhistorianmcp.tools.ListRoomsAndFunctionsTool;
import de.clausfriedrich.ccuhistorianmcp.tools.SearchDataPointsTool;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualHistorian;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;

/**
 * Entry point. The transport is chosen with {@code MCP_TRANSPORT} (see {@link ServerConfig}):
 * <ul>
 * <li>{@code stdio} (default): stdin/stdout, the way Claude Desktop starts the server.
 * stdout then belongs to the MCP protocol alone; all messages go through SLF4J to stderr
 * (see {@code simplelogger.properties}). Never use {@code System.out.println}!</li>
 * <li>{@code http}: Streamable HTTP with bearer token, for the container
 * (see {@link HttpTransportServer}).</li>
 * </ul>
 * Protocol: "legacy" generation of the SDK (specification up to 2025-11-25).
 */
public final class CcuHistorianMcpServer {

	private static final Logger log = LoggerFactory.getLogger(CcuHistorianMcpServer.class);

	static final String SERVER_NAME = "ccu-historian-mcp";

	private static final String INSTRUCTIONS = """
			Read-only access to the HomeMatic archive data in the CCU-Historian. \
			This server never switches or writes anything. \
			Workflow: first find the Historian ID with 'search_datapoints' (rooms and functions are listed by \
			'list_rooms_and_functions'), then evaluate with the ID. \
			Current values: 'get_latest_values' (or 'search_datapoints' with includeLatestValue). \
			Min/max with time, mean, per interval: 'get_statistics'. \
			Runtimes and switching counts of BOOL/ENUM/ALARM: 'get_state_durations'. \
			Consumption from meter readings: 'get_counter_delta'. \
			Raw values in detail: 'get_timeseries'. Metadata and whether a sensor still reports: \
			'get_datapoint_details'. \
			Data points with negative IDs ('computed': true) are computed by this server, e.g. sunrise and \
			sunset, twilight and the moon from the location; find them with 'search_datapoints' like any other. \
			Their states (BOOL) consist only of their changes: rise and set times come from 'get_timeseries', \
			durations such as the day length from 'get_state_durations'. Only for them may a range lie in the \
			future. \
			The evaluations compute on the server; prefer them to loading raw values. \
			Times: ISO 8601 with offset, 'now', 'today', 'yesterday', 'tomorrow', '-12h', '-7d', 'yesterday+18h'. \
			All results use local time Europe/Berlin and state the resolved range. \
			A range may cover at most %d days per call; split longer ones into several calls. \
			Check timestamps: a sensor whose latest value is old has stopped reporting.""";

	private CcuHistorianMcpServer() {
	}

	public static void main(String[] args) {
		HistorianConfig historianConfig;
		ServerConfig serverConfig;
		Optional<VirtualConfig> virtualConfig;
		Limits limits;
		try {
			historianConfig = HistorianConfig.fromEnvironment(System.getenv());
			serverConfig = ServerConfig.fromEnvironment(System.getenv());
			virtualConfig = VirtualConfig.fromEnvironment(System.getenv());
			limits = Limits.fromEnvironment(System.getenv());
		}
		catch (IllegalArgumentException e) {
			log.error("Configuration error: {}", e.getMessage());
			System.exit(1);
			return;
		}

		McpJsonMapper jsonMapper = McpJsonDefaults.getMapper();
		HistorianReader archive = new HistorianClient(historianConfig);
		// Virtual data points are computed in front of the Historian; the tools do not notice the difference.
		HistorianReader historian = virtualConfig
			.<HistorianReader>map(config -> new VirtualHistorian(archive, config, Clock.tickMillis(TimeSpec.ZONE)))
			.orElse(archive);
		int virtualCount = virtualConfig.map(config -> config.dataPoints().size()).orElse(0);

		switch (serverConfig.transport()) {
			case STDIO -> {
				McpSyncServer server = configure(McpServer.sync(new StdioServerTransportProvider(jsonMapper)),
						historian, jsonMapper, limits)
					.build();
				Runtime.getRuntime().addShutdownHook(new Thread(server::closeGracefully, "mcp-shutdown"));
				// No need to wait here: the STDIO transport keeps the process alive with its own
				// threads until stdin is closed.
			}
			case HTTP -> {
				HttpTransportServer server;
				try {
					server = HttpTransportServer.start(serverConfig.bindAddress(), serverConfig.port(),
							serverConfig.authToken(), limits.requestsPerMinute(), jsonMapper,
							spec -> configure(spec, historian, jsonMapper, limits).build());
				}
				catch (Exception e) {
					log.error("Could not start the HTTP server: {}", e.getMessage());
					System.exit(1);
					return;
				}
				Runtime.getRuntime().addShutdownHook(new Thread(() -> {
					try {
						server.close();
					}
					catch (Exception e) {
						log.warn("Error while stopping the HTTP server: {}", e.getMessage());
					}
				}, "mcp-shutdown"));
				// Jetty's threads keep the process alive until it is stopped.
			}
		}
		// the location of the virtual data points is private and not logged
		log.info("{} {} started, {}, {}, {}, {} virtual data points", SERVER_NAME, version(), serverConfig,
				historianConfig, limits, virtualCount);
	}

	/**
	 * Sets server info, instructions, capabilities and tools. Shared by both transports
	 * (and by the tests), so that STDIO and HTTP offer exactly the same.
	 */
	public static <S extends McpServer.SyncSpecification<S>> S configure(S spec, HistorianReader historian,
			McpJsonMapper jsonMapper, Limits limits) {
		// whole milliseconds, like the Historian's timestamps
		return configure(spec, historian, jsonMapper, limits, Clock.tickMillis(TimeSpec.ZONE));
	}

	/** As above, with a fixed clock for tests. */
	public static <S extends McpServer.SyncSpecification<S>> S configure(S spec, HistorianReader historian,
			McpJsonMapper jsonMapper, Limits limits, Clock clock) {
		CallLimiter limiter = new CallLimiter(limits);
		// The SDK's builder methods return the general type SyncSpecification<S>, not S.
		// They modify the builder itself, so we call them one by one and return the original object.
		spec.serverInfo(SERVER_NAME, version());
		spec.instructions(INSTRUCTIONS.formatted(limits.rangeDays()));
		spec.capabilities(ServerCapabilities.builder().tools(false).build());
		spec.tools(limiter.limit(new SearchDataPointsTool(historian, jsonMapper, clock).specification()),
				limiter.limit(new ListRoomsAndFunctionsTool(historian, jsonMapper).specification()),
				limiter.limit(new GetLatestValuesTool(historian, jsonMapper, clock).specification()),
				limiter.limit(new GetStatisticsTool(historian, jsonMapper, clock).specification()),
				limiter.limit(new GetTimeSeriesTool(historian, jsonMapper, clock).specification()),
				limiter.limit(new GetStateDurationsTool(historian, jsonMapper, clock).specification()),
				limiter.limit(new GetCounterDeltaTool(historian, jsonMapper, clock).specification()),
				limiter.limit(new GetDataPointDetailsTool(historian, jsonMapper, clock).specification()));
		return spec;
	}

	/** Version from the JAR manifest; there is none when started from the IDE. */
	static String version() {
		String version = CcuHistorianMcpServer.class.getPackage().getImplementationVersion();
		return version == null ? "dev" : version;
	}

}
