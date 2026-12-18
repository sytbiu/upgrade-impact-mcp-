package io.github.sytbiu.upgradeimpact.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import io.github.sytbiu.upgradeimpact.check.CompatibilityCheckerTest;
import io.github.sytbiu.upgradeimpact.maven.MavenRepository;
import io.github.sytbiu.upgradeimpact.testutil.FakeRepository;
import io.github.sytbiu.upgradeimpact.testutil.TestJava;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;

/** Talks JSON-RPC to the real server over its stdio transport, as an MCP client would. */
class McpServerTest {

	@TempDir
	static Path work;

	static FakeRepository repository;

	static Path appClasses;

	static McpSyncServer server;

	static PipedOutputStream toServer;

	static BufferedReader fromServer;

	static final ObjectMapper JSON = new ObjectMapper();

	static final ExecutorService READER = Executors.newSingleThreadExecutor();

	static int nextId = 1;

	@BeforeAll
	static void start() throws IOException {
		repository = new FakeRepository();
		publish("1.0", TestJava.jar(TestJava.compile(work, "v1", CompatibilityCheckerTest.libV1()),
				work.resolve("v1.jar")));
		publish("2.0", TestJava.jar(TestJava.compile(work, "v2", CompatibilityCheckerTest.libV2()),
				work.resolve("v2.jar")));
		repository.put("org/example/lib/maven-metadata.xml", """
				<metadata><versioning><versions><version>1.0</version><version>2.0</version>\
				<version>3.0-beta1</version></versions></versioning></metadata>""".getBytes(StandardCharsets.UTF_8));
		appClasses = TestJava.compile(work, "app", CompatibilityCheckerTest.app(), work.resolve("v1.jar"));

		PipedInputStream serverIn = new PipedInputStream(1 << 20);
		toServer = new PipedOutputStream(serverIn);
		PipedOutputStream serverOut = new PipedOutputStream();
		fromServer = new BufferedReader(
				new InputStreamReader(new PipedInputStream(serverOut, 1 << 20), StandardCharsets.UTF_8));
		UpgradeImpactTools tools = new UpgradeImpactTools(
				new MavenRepository(repository.url(), work.resolve("cache")));
		server = UpgradeImpactServer.start(
				new StdioServerTransportProvider(McpJsonDefaults.getMapper(), serverIn, serverOut), tools);

		JsonNode init = request("initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
				"clientInfo", Map.of("name", "test", "version", "1")));
		assertEquals(UpgradeImpactServer.NAME, init.at("/result/serverInfo/name").asString());
		notify("notifications/initialized");
	}

	@AfterAll
	static void stop() {
		server.closeGracefully();
		repository.close();
		READER.shutdownNow();
	}

	private static void publish(String version, Path jar) throws IOException {
		byte[] bytes = Files.readAllBytes(jar);
		String path = "org/example/lib/" + version + "/lib-" + version + ".jar";
		repository.put(path, bytes);
		repository.put(path + ".sha1", sha1(bytes).getBytes(StandardCharsets.US_ASCII));
	}

	private static String sha1(byte[] bytes) {
		try {
			return java.util.HexFormat.of()
				.formatHex(java.security.MessageDigest.getInstance("SHA-1").digest(bytes));
		}
		catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void send(Map<String, Object> message) throws IOException {
		toServer.write((JSON.writeValueAsString(message) + "\n").getBytes(StandardCharsets.UTF_8));
		toServer.flush();
	}

	private static void notify(String method) throws IOException {
		send(Map.of("jsonrpc", "2.0", "method", method));
	}

	private static JsonNode request(String method, Object params) throws IOException {
		int id = nextId++;
		send(Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", params));
		while (true) {
			Future<String> line = READER.submit(fromServer::readLine);
			String text;
			try {
				text = line.get(60, TimeUnit.SECONDS);
			}
			catch (Exception e) {
				throw new AssertionError("No answer to " + method, e);
			}
			assertNotNull(text, "server closed its output");
			JsonNode node = JSON.readTree(text);
			if (node.has("id") && node.get("id").asInt() == id) {
				return node;
			}
		}
	}

	private static JsonNode call(String tool, Map<String, Object> arguments) throws IOException {
		return request("tools/call", Map.of("name", tool, "arguments", arguments)).get("result");
	}

	@Test
	void listsThreeReadOnlyTools() throws IOException {
		JsonNode tools = request("tools/list", Map.of()).at("/result/tools");
		assertEquals(3, tools.size());
		List<String> names = List.of(tools.get(0).get("name").asString(), tools.get(1).get("name").asString(),
				tools.get(2).get("name").asString());
		assertEquals(List.of("check_dependency_upgrade", "list_versions", "describe_class"), names);
		for (JsonNode tool : tools) {
			assertTrue(tool.at("/annotations/readOnlyHint").asBoolean(), tool.toString());
			assertFalse(tool.at("/annotations/destructiveHint").asBoolean(true), tool.toString());
		}
	}

	@Test
	void checksAnUpgradeEndToEnd() throws IOException {
		JsonNode result = call("check_dependency_upgrade", Map.of("project_path", appClasses.toString(), "group_id",
				"org.example", "artifact_id", "lib", "from_version", "1.0", "to_version", "2.0"));
		assertFalse(result.get("isError").asBoolean(), result.toString());
		String text = result.at("/content/0/text").asString();
		assertTrue(text.contains("breaks 13 APIs your code uses"), text);
		assertTrue(text.contains("lib.Api.greet(java.lang.String)"), text);
		assertEquals(13, result.at("/structuredContent/breaking").asInt());
	}

	@Test
	void listsVersions() throws IOException {
		JsonNode result = call("list_versions", Map.of("group_id", "org.example", "artifact_id", "lib"));
		String text = result.at("/content/0/text").asString();
		assertTrue(text.contains("Newest stable version: 2.0"), text);
		assertFalse(text.contains("3.0-beta1"), text);
		JsonNode withPre = call("list_versions",
				Map.of("group_id", "org.example", "artifact_id", "lib", "include_pre_releases", true));
		assertTrue(withPre.at("/content/0/text").asString().contains("3.0-beta1 (pre-release)"));
	}

	@Test
	void describesAClass() throws IOException {
		JsonNode result = call("describe_class", Map.of("group_id", "org.example", "artifact_id", "lib", "version",
				"2.0", "class_name", "lib.Api"));
		String text = result.at("/content/0/text").asString();
		assertTrue(text.contains("java.lang.String lib.Api.greet(java.lang.CharSequence)"), text);
		assertTrue(text.contains("protected void lib.Api.protectedLater()"), text);
		assertTrue(text.contains("void lib.Api.deprecateLater() [deprecated]"), text);
		assertTrue(text.contains("new lib.Api()"), text);
	}

	@Test
	void badInputBecomesAToolErrorNotACrash() throws IOException {
		JsonNode result = call("describe_class", Map.of("group_id", "org.example", "artifact_id", "lib", "version",
				"2.0", "class_name", "lib.Nope"));
		assertTrue(result.get("isError").asBoolean(), result.toString());
		JsonNode traversal = call("list_versions", Map.of("group_id", "../../etc", "artifact_id", "lib"));
		assertTrue(traversal.get("isError").asBoolean(), traversal.toString());
		assertTrue(traversal.at("/content/0/text").asString().contains("Invalid group_id"));
		JsonNode missingProject = call("check_dependency_upgrade", Map.of("project_path", "/no/such/dir", "group_id",
				"org.example", "artifact_id", "lib", "from_version", "1.0", "to_version", "2.0"));
		assertTrue(missingProject.get("isError").asBoolean());
		assertTrue(missingProject.at("/content/0/text").asString().contains("does not exist"));
	}

}
