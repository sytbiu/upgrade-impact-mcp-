package io.github.sytbiu.upgradeimpact.maven;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Reads version lists and downloads jars from a Maven repository (Maven Central by default).
 *
 * <p>
 * Downloaded jars are checked against the repository's SHA-1 file and cached, so each version is
 * fetched once.
 */
public final class MavenRepository {

	public static final String DEFAULT_URL = "https://repo.maven.apache.org/maven2/";

	/** Version parts (split at separators and letter/digit boundaries) that mark a pre-release. */
	private static final java.util.Set<String> PRE_RELEASE_WORDS = java.util.Set.of("alpha", "a", "beta", "b", "rc",
			"cr", "m", "milestone", "snapshot", "preview", "ea", "dev", "incubating", "pr");

	private static final Pattern VERSION_PARTS = Pattern.compile("[.\\-_+]|(?<=\\d)(?=\\p{Alpha})|(?<=\\p{Alpha})(?=\\d)");

	private final URI baseUrl;

	private final Path cacheDir;

	private final HttpClient http;

	public MavenRepository(URI baseUrl, Path cacheDir) {
		String text = baseUrl.toString();
		this.baseUrl = URI.create(text.endsWith("/") ? text : text + "/");
		String scheme = this.baseUrl.getScheme();
		if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
			throw new IllegalArgumentException("Repository URL must be http or https: " + baseUrl);
		}
		this.cacheDir = cacheDir;
		this.http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(20))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();
	}

	/**
	 * The repository named by {@code UPGRADE_IMPACT_MAVEN_REPO} (default Maven Central), cached in
	 * {@code UPGRADE_IMPACT_CACHE} (default {@code ~/.cache/upgrade-impact-mcp}).
	 */
	public static MavenRepository fromEnvironment() {
		String url = System.getenv("UPGRADE_IMPACT_MAVEN_REPO");
		String cache = System.getenv("UPGRADE_IMPACT_CACHE");
		Path cacheDir = cache != null && !cache.isBlank() ? Path.of(cache)
				: Path.of(System.getProperty("user.home"), ".cache", "upgrade-impact-mcp");
		return new MavenRepository(URI.create(url != null && !url.isBlank() ? url : DEFAULT_URL), cacheDir);
	}

	public URI baseUrl() {
		return baseUrl;
	}

	/** One published version. */
	public record Version(String version, boolean preRelease) {
	}

	/** Versions listed in maven-metadata.xml, newest first (the order the repository lists them, reversed). */
	public List<Version> versions(Coordinates coordinates) {
		URI uri = baseUrl.resolve(coordinates.path() + "/maven-metadata.xml");
		byte[] body = get(uri, "the version list of " + coordinates);
		List<String> listed = parseVersions(body);
		List<Version> result = new ArrayList<>();
		for (String version : listed) {
			result.add(new Version(version, isPreRelease(version)));
		}
		Collections.reverse(result);
		return result;
	}

	static boolean isPreRelease(String version) {
		String[] parts = VERSION_PARTS.split(version.toLowerCase(Locale.ROOT));
		for (int i = 0; i < parts.length; i++) {
			String part = parts[i];
			if (!PRE_RELEASE_WORDS.contains(part)) {
				continue;
			}
			// Single letters (a, b, m) only count when a number follows, as in 1.0-M2 or 2.0b1.
			if (part.length() > 1 || (i + 1 < parts.length && parts[i + 1].chars().allMatch(Character::isDigit)
					&& !parts[i + 1].isEmpty())) {
				return true;
			}
		}
		return false;
	}

	static List<String> parseVersions(byte[] xml) {
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
			factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
			factory.setXIncludeAware(false);
			factory.setExpandEntityReferences(false);
			DocumentBuilder builder = factory.newDocumentBuilder();
			builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
			Document document = builder.parse(new ByteArrayInputStream(xml));
			NodeList nodes = document.getElementsByTagName("version");
			List<String> versions = new ArrayList<>();
			for (int i = 0; i < nodes.getLength(); i++) {
				Element element = (Element) nodes.item(i);
				// Only versions inside <versioning><versions>; the top-level <version> of
				// some metadata files is a single value, not the list.
				if (element.getParentNode() != null && "versions".equals(element.getParentNode().getNodeName())) {
					String text = element.getTextContent().trim();
					if (!text.isEmpty()) {
						versions.add(text);
					}
				}
			}
			return versions;
		}
		catch (ParserConfigurationException | SAXException | IOException e) {
			throw new IllegalStateException("Could not read maven-metadata.xml: " + e.getMessage(), e);
		}
	}

	/** Downloads (or reuses from the cache) the main jar of one version. */
	public Path jar(Coordinates coordinates, String version) {
		String checked = Coordinates.requireVersion(version);
		String fileName = coordinates.artifactId() + "-" + checked + ".jar";
		String relative = coordinates.path() + "/" + checked + "/" + fileName;
		Path target = cacheDir.resolve(relative);
		if (Files.isRegularFile(target)) {
			return target;
		}
		URI jarUri = baseUrl.resolve(relative);
		byte[] jar = get(jarUri, coordinates + ":" + checked + " (if this version exists, it may have no jar,"
				+ " e.g. a pom-only or BOM artifact)");
		byte[] sha1File = get(baseUrl.resolve(relative + ".sha1"), "the checksum of " + coordinates + ":" + checked);
		String expected = new String(sha1File, StandardCharsets.US_ASCII).trim().split("\\s+")[0]
			.toLowerCase(Locale.ROOT);
		String actual = sha1(jar);
		if (!actual.equals(expected)) {
			throw new IllegalStateException("Checksum mismatch for " + jarUri + ": expected " + expected + ", got "
					+ actual + ". The download was discarded.");
		}
		try {
			Files.createDirectories(target.getParent());
			Path temp = Files.createTempFile(target.getParent(), fileName, ".part");
			try (InputStream in = new ByteArrayInputStream(jar)) {
				Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
			}
			try {
				Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			}
			catch (AtomicMoveNotSupportedException e) {
				Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException("Could not save " + fileName + " to " + target.getParent(), e);
		}
		return target;
	}

	private byte[] get(URI uri, String what) {
		HttpRequest request = HttpRequest.newBuilder(uri)
			.timeout(Duration.ofSeconds(120))
			.header("User-Agent", "upgrade-impact-mcp")
			.GET()
			.build();
		try {
			HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
			if (response.statusCode() == 404) {
				throw new IllegalArgumentException("Not found in " + baseUrl + ": " + what + ".");
			}
			if (response.statusCode() != 200) {
				throw new IllegalStateException(
						"Repository answered HTTP " + response.statusCode() + " for " + uri + ".");
			}
			return response.body();
		}
		catch (IOException e) {
			throw new UncheckedIOException("Could not reach " + uri + ": " + e.getMessage(), e);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while downloading " + uri, e);
		}
	}

	static String sha1(byte[] data) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}
