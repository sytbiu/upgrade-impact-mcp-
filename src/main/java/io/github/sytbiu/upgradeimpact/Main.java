package io.github.sytbiu.upgradeimpact;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import io.github.sytbiu.upgradeimpact.check.Report;
import io.github.sytbiu.upgradeimpact.maven.Coordinates;
import io.github.sytbiu.upgradeimpact.maven.MavenRepository;
import io.github.sytbiu.upgradeimpact.mcp.UpgradeImpactServer;
import io.github.sytbiu.upgradeimpact.mcp.UpgradeImpactTools;

/**
 * Entry point. With no arguments it runs the MCP server on stdio. With {@code check} it runs one
 * check from the command line, prints Markdown and exits with 1 when something breaks.
 */
public final class Main {

	private static final String USAGE = """
			Usage:
			  java -jar upgrade-impact-mcp.jar                 run the MCP server on stdio
			  java -jar upgrade-impact-mcp.jar check --project <classes dir or jar> \\
			      --artifact <group:artifact> --from <version> --to <version> [--max-usages <n>]

			Exit codes for check: 0 nothing breaks, 1 breaking changes found, 2 usage or download error.
			""";

	private Main() {
	}

	public static void main(String[] args) {
		if (args.length > 0) {
			// The report uses a few non-ASCII characters; don't let the platform charset mangle them.
			System.setOut(new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true,
					java.nio.charset.StandardCharsets.UTF_8));
		}
		if (args.length == 0) {
			UpgradeImpactServer.start(new UpgradeImpactTools(MavenRepository.fromEnvironment()));
			return;
		}
		if ("check".equals(args[0])) {
			System.exit(runCheck(args));
		}
		if ("--help".equals(args[0]) || "-h".equals(args[0])) {
			System.out.print(USAGE);
			return;
		}
		if ("--version".equals(args[0])) {
			System.out.println(UpgradeImpactServer.NAME + " " + UpgradeImpactServer.VERSION);
			return;
		}
		System.err.print(USAGE);
		System.exit(2);
	}

	static int runCheck(String[] args) {
		Map<String, String> options = new HashMap<>();
		for (int i = 1; i < args.length; i++) {
			String key = args[i];
			if (!key.startsWith("--") || i + 1 >= args.length) {
				System.err.println("Unexpected argument: " + key);
				System.err.print(USAGE);
				return 2;
			}
			options.put(key.substring(2), args[++i]);
		}
		for (String required : new String[] { "project", "artifact", "from", "to" }) {
			if (!options.containsKey(required)) {
				System.err.println("Missing --" + required);
				System.err.print(USAGE);
				return 2;
			}
		}
		try {
			UpgradeImpactTools tools = new UpgradeImpactTools(MavenRepository.fromEnvironment());
			int maxUsages = Integer.parseInt(options.getOrDefault("max-usages", "5"));
			Report report = tools.checkUpgrade(Path.of(options.get("project")),
					Coordinates.parse(options.get("artifact")), options.get("from"), options.get("to"), maxUsages);
			System.out.print(report.toMarkdown());
			return report.hasBreakingChanges() ? 1 : 0;
		}
		catch (RuntimeException e) {
			System.err.println("Error: " + e.getMessage());
			return 2;
		}
	}

}
