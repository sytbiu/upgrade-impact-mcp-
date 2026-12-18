package io.github.sytbiu.upgradeimpact.maven;

import java.util.regex.Pattern;

/** Validated Maven coordinates. Validation keeps user input from steering the download URL. */
public record Coordinates(String groupId, String artifactId) {

	private static final Pattern ID = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.\\-]*");

	private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.\\-+]*");

	public Coordinates {
		groupId = requireId("group_id", groupId);
		artifactId = requireId("artifact_id", artifactId);
	}

	/** Parses {@code group:artifact}. */
	public static Coordinates parse(String value) {
		if (value == null) {
			throw new IllegalArgumentException("Expected group:artifact");
		}
		String[] parts = value.trim().split(":");
		if (parts.length != 2) {
			throw new IllegalArgumentException("Expected group:artifact, got '" + value + "'");
		}
		return new Coordinates(parts[0], parts[1]);
	}

	private static String requireId(String what, String value) {
		String trimmed = value == null ? "" : value.trim();
		if (!ID.matcher(trimmed).matches() || trimmed.contains("..")) {
			throw new IllegalArgumentException("Invalid " + what + ": '" + value + "'");
		}
		return trimmed;
	}

	public static String requireVersion(String version) {
		String trimmed = version == null ? "" : version.trim();
		if (!VERSION.matcher(trimmed).matches() || trimmed.contains("..")) {
			throw new IllegalArgumentException("Invalid version: '" + version + "'");
		}
		return trimmed;
	}

	/** Repository path of the artifact directory, e.g. {@code com/google/guava/guava}. */
	public String path() {
		return groupId.replace('.', '/') + "/" + artifactId;
	}

	@Override
	public String toString() {
		return groupId + ":" + artifactId;
	}

}
