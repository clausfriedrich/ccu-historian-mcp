package de.clausfriedrich.ccuhistorianmcp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.clausfriedrich.ccuhistorianmcp.historian.HistorianClient;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianConfig;
import de.clausfriedrich.ccuhistorianmcp.tools.SearchDataPointsTool;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;

/**
 * Entry point: MCP server over STDIO (stdin/stdout), the way Claude Desktop starts it.
 * <p>
 * Important: with STDIO, stdout belongs to the MCP protocol alone. All messages
 * go through SLF4J to stderr (see {@code simplelogger.properties}).
 * Never use {@code System.out.println}!
 * <p>
 * Protocol: "legacy" generation of the SDK (specification up to 2025-11-25).
 */
public final class CcuHistorianMcpServer {

	private static final Logger log = LoggerFactory.getLogger(CcuHistorianMcpServer.class);

	static final String SERVER_NAME = "ccu-historian-mcp";

	private static final String INSTRUCTIONS = """
			Read-only access to the HomeMatic archive data in the CCU-Historian. \
			This server never switches anything. \
			Use 'search_datapoints' to find the Historian ID of a data point.""";

	private CcuHistorianMcpServer() {
	}

	public static void main(String[] args) {
		HistorianConfig config;
		try {
			config = HistorianConfig.fromEnvironment(System.getenv());
		}
		catch (IllegalArgumentException e) {
			log.error("Configuration error: {}", e.getMessage());
			System.exit(1);
			return;
		}

		McpJsonMapper jsonMapper = McpJsonDefaults.getMapper();
		HistorianClient historian = new HistorianClient(config);

		McpSyncServer server = McpServer.sync(new StdioServerTransportProvider(jsonMapper))
			.serverInfo(SERVER_NAME, version())
			.instructions(INSTRUCTIONS)
			.capabilities(ServerCapabilities.builder().tools(false).build())
			.tools(new SearchDataPointsTool(historian::getAllDataPoints, jsonMapper).specification())
			.build();

		Runtime.getRuntime().addShutdownHook(new Thread(server::closeGracefully, "mcp-shutdown"));
		log.info("{} {} started, {}", SERVER_NAME, version(), config);
		// No need to wait here: the STDIO transport keeps the process alive with its own
		// threads until stdin is closed.
	}

	/** Version from the JAR manifest; there is none when started from the IDE. */
	static String version() {
		String version = CcuHistorianMcpServer.class.getPackage().getImplementationVersion();
		return version == null ? "dev" : version;
	}

}
