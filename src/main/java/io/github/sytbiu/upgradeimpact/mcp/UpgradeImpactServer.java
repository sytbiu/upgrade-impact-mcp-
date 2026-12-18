package io.github.sytbiu.upgradeimpact.mcp;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import io.github.sytbiu.upgradeimpact.check.Report;
import io.github.sytbiu.upgradeimpact.maven.Coordinates;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import io.modelcontextprotocol.spec.McpServerTransportProvider;

/** The MCP server: three read-only tools over stdio. */
public final class UpgradeImpactServer {

	public static final String NAME = "upgrade-impact-mcp";

	public static final String VERSION = "0.1.0";

	static final String INSTRUCTIONS = """
			Answers "will upgrading this Maven dependency break my Java code?" by checking the \
			project's compiled classes against both versions of the library, using the JVM's own \
			linking rules. Build the project first, then pass its classes directory \
			(target/classes, build/classes/java/main) or jar. Use list_versions to pick a target \
			version and describe_class to see the exact API of a class in a given version.""";

	private UpgradeImpactServer() {
	}

	public static McpSyncServer start(UpgradeImpactTools tools) {
		return start(new StdioServerTransportProvider(McpJsonDefaults.getMapper()), tools);
	}

	public static McpSyncServer start(McpServerTransportProvider transport, UpgradeImpactTools tools) {
		return McpServer.sync(transport)
			.serverInfo(NAME, VERSION)
			.instructions(INSTRUCTIONS)
			.capabilities(ServerCapabilities.builder().tools(false).build())
			.tools(toolSpecifications(tools))
			.build();
	}

	static List<SyncToolSpecification> toolSpecifications(UpgradeImpactTools tools) {
		return List.of(checkUpgradeTool(tools), listVersionsTool(tools), describeClassTool(tools));
	}

	private static SyncToolSpecification checkUpgradeTool(UpgradeImpactTools tools) {
		Map<String, Object> schema = objectSchema(Map.of(
				"project_path", stringProperty("Absolute path to the project's compiled classes directory "
						+ "(e.g. /work/app/target/classes) or to its jar. Build the project first."),
				"group_id", stringProperty("Maven groupId of the dependency, e.g. com.google.guava"),
				"artifact_id", stringProperty("Maven artifactId of the dependency, e.g. guava"),
				"from_version", stringProperty("The version the project uses now, e.g. 20.0"),
				"to_version", stringProperty("The version to upgrade to, e.g. 33.4.0-jre"),
				"max_usages_per_issue", Map.of("type", "integer", "minimum", 1, "maximum", 100, "description",
						"How many places in the code to list for each problem (default 5)")),
				List.of("project_path", "group_id", "artifact_id", "from_version", "to_version"));
		Tool tool = Tool.builder("check_dependency_upgrade", schema)
			.title("Check a dependency upgrade against your code")
			.description("Finds every class, method and field of a Maven dependency that the project's "
					+ "compiled code uses, and checks each one against the target version: removed or "
					+ "changed methods, removed classes, static/instance changes, reduced visibility, "
					+ "classes made final, new abstract methods your classes must implement, overrides "
					+ "the library no longer calls, and newly deprecated APIs. Each problem lists where "
					+ "it is used. Downloads both jars from Maven Central (checksum-verified, cached).")
			.annotations(readOnly("Check a dependency upgrade"))
			.build();
		return spec(tool, args -> {
			Report report = tools.checkUpgrade(Path.of(requireString(args, "project_path")),
					new Coordinates(requireString(args, "group_id"), requireString(args, "artifact_id")),
					requireString(args, "from_version"), requireString(args, "to_version"),
					optionalInt(args, "max_usages_per_issue", UpgradeImpactTools.DEFAULT_MAX_USAGES));
			return new UpgradeImpactTools.ToolOutput(report.toMarkdown(), report.toMap());
		});
	}

	private static SyncToolSpecification listVersionsTool(UpgradeImpactTools tools) {
		Map<String, Object> schema = objectSchema(Map.of(
				"group_id", stringProperty("Maven groupId, e.g. com.fasterxml.jackson.core"),
				"artifact_id", stringProperty("Maven artifactId, e.g. jackson-databind"),
				"include_pre_releases", Map.of("type", "boolean", "description",
						"Also list alpha, beta, RC, milestone and snapshot versions (default false)"),
				"limit", Map.of("type", "integer", "minimum", 1, "maximum", 500, "description",
						"How many versions to return, newest first (default 30)")),
				List.of("group_id", "artifact_id"));
		Tool tool = Tool.builder("list_versions", schema)
			.title("List published versions")
			.description("Lists the versions of a Maven artifact published on Maven Central, newest first, "
					+ "marking pre-releases. Use it to choose a to_version for check_dependency_upgrade.")
			.annotations(readOnly("List published versions"))
			.build();
		return spec(tool, args -> tools.listVersions(
				new Coordinates(requireString(args, "group_id"), requireString(args, "artifact_id")),
				Boolean.TRUE.equals(args.get("include_pre_releases")), optionalInt(args, "limit", 30)));
	}

	private static SyncToolSpecification describeClassTool(UpgradeImpactTools tools) {
		Map<String, Object> schema = objectSchema(Map.of(
				"group_id", stringProperty("Maven groupId, e.g. com.google.guava"),
				"artifact_id", stringProperty("Maven artifactId, e.g. guava"),
				"version", stringProperty("Exact version, e.g. 33.4.0-jre"),
				"class_name", stringProperty("Fully qualified class name, e.g. com.google.common.base.Strings"),
				"member_filter", stringProperty("Optional: only members whose name contains this text")),
				List.of("group_id", "artifact_id", "version", "class_name"));
		Tool tool = Tool.builder("describe_class", schema)
			.title("Show a class's API in one version")
			.description("Shows the exact public and protected constructors, methods and fields of one "
					+ "class in one version of a Maven artifact, read from the published jar, with "
					+ "deprecation marks. Use it to write code against the API that really exists.")
			.annotations(readOnly("Show a class's API"))
			.build();
		return spec(tool, args -> tools.describeClass(
				new Coordinates(requireString(args, "group_id"), requireString(args, "artifact_id")),
				requireString(args, "version"), requireString(args, "class_name"),
				args.get("member_filter") instanceof String filter ? filter : null));
	}

	private static SyncToolSpecification spec(Tool tool,
			Function<Map<String, Object>, UpgradeImpactTools.ToolOutput> body) {
		return SyncToolSpecification.builder().tool(tool).callHandler((exchange, request) -> {
			Map<String, Object> args = request.arguments() == null ? Map.of() : request.arguments();
			try {
				UpgradeImpactTools.ToolOutput output = body.apply(args);
				return CallToolResult.builder()
					.content(List.of(new McpSchema.TextContent(output.markdown())))
					.structuredContent(output.data())
					.isError(false)
					.build();
			}
			catch (RuntimeException e) {
				String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
				return CallToolResult.builder()
					.content(List.of(new McpSchema.TextContent("Error: " + message)))
					.isError(true)
					.build();
			}
		}).build();
	}

	private static ToolAnnotations readOnly(String title) {
		return ToolAnnotations.builder()
			.title(title)
			.readOnlyHint(true)
			.destructiveHint(false)
			.idempotentHint(true)
			.openWorldHint(true)
			.build();
	}

	private static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
		Map<String, Object> schema = new LinkedHashMap<>();
		schema.put("type", "object");
		schema.put("properties", new LinkedHashMap<>(properties));
		schema.put("required", required);
		schema.put("additionalProperties", false);
		return schema;
	}

	private static Map<String, Object> stringProperty(String description) {
		return Map.of("type", "string", "minLength", 1, "description", description);
	}

	static String requireString(Map<String, Object> args, String name) {
		Object value = args.get(name);
		if (!(value instanceof String text) || text.isBlank()) {
			throw new IllegalArgumentException("Missing required argument: " + name);
		}
		return text.trim();
	}

	static int optionalInt(Map<String, Object> args, String name, int fallback) {
		Object value = args.get(name);
		if (value instanceof Number number) {
			return number.intValue();
		}
		return fallback;
	}

}
