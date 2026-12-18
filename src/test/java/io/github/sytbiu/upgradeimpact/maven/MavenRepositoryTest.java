package io.github.sytbiu.upgradeimpact.maven;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.github.sytbiu.upgradeimpact.maven.MavenRepository.Version;
import io.github.sytbiu.upgradeimpact.testutil.FakeRepository;

class MavenRepositoryTest {

	static final String METADATA = """
			<?xml version="1.0" encoding="UTF-8"?>
			<metadata>
			  <groupId>org.example</groupId>
			  <artifactId>demo</artifactId>
			  <versioning>
			    <latest>2.0.0-RC1</latest>
			    <release>2.0.0-RC1</release>
			    <versions>
			      <version>1.0.0</version>
			      <version>1.1.0</version>
			      <version>2.0.0-RC1</version>
			    </versions>
			  </versioning>
			</metadata>
			""";

	@TempDir
	Path cache;

	FakeRepository server;

	MavenRepository repository;

	final Coordinates demo = new Coordinates("org.example", "demo");

	@BeforeEach
	void start() {
		server = new FakeRepository();
		repository = new MavenRepository(server.url(), cache);
	}

	@AfterEach
	void stop() {
		server.close();
	}

	@Test
	void listsVersionsNewestFirstAndMarksPreReleases() {
		server.put("org/example/demo/maven-metadata.xml", METADATA.getBytes(StandardCharsets.UTF_8));
		List<Version> versions = repository.versions(demo);
		assertEquals(List.of(new Version("2.0.0-RC1", true), new Version("1.1.0", false),
				new Version("1.0.0", false)), versions);
	}

	@Test
	void unknownArtifactGivesAClearError() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> repository.versions(demo));
		assertTrue(e.getMessage().contains("Not found"), e.getMessage());
	}

	@Test
	void metadataWithADoctypeIsRejected() {
		String hostile = """
				<?xml version="1.0"?>
				<!DOCTYPE metadata [<!ENTITY x SYSTEM "file:///etc/passwd">]>
				<metadata><versioning><versions><version>&x;</version></versions></versioning></metadata>
				""";
		server.put("org/example/demo/maven-metadata.xml", hostile.getBytes(StandardCharsets.UTF_8));
		assertThrows(IllegalStateException.class, () -> repository.versions(demo));
	}

	@Test
	void downloadsVerifiesAndCachesAJar() throws Exception {
		byte[] jar = "pretend jar".getBytes(StandardCharsets.UTF_8);
		server.put("org/example/demo/1.0.0/demo-1.0.0.jar", jar);
		server.put("org/example/demo/1.0.0/demo-1.0.0.jar.sha1",
				(MavenRepository.sha1(jar) + "  demo-1.0.0.jar\n").getBytes(StandardCharsets.US_ASCII));
		Path first = repository.jar(demo, "1.0.0");
		assertArrayEquals(jar, Files.readAllBytes(first));
		int requestsAfterFirst = server.requests().size();
		Path second = repository.jar(demo, "1.0.0");
		assertEquals(first, second);
		assertEquals(requestsAfterFirst, server.requests().size(), "second call must come from the cache");
	}

	@Test
	void checksumMismatchIsRejectedAndNothingIsCached() {
		server.put("org/example/demo/1.0.0/demo-1.0.0.jar", "tampered".getBytes(StandardCharsets.UTF_8));
		server.put("org/example/demo/1.0.0/demo-1.0.0.jar.sha1",
				"0000000000000000000000000000000000000000".getBytes(StandardCharsets.US_ASCII));
		IllegalStateException e = assertThrows(IllegalStateException.class, () -> repository.jar(demo, "1.0.0"));
		assertTrue(e.getMessage().contains("Checksum mismatch"), e.getMessage());
		assertFalse(Files.exists(cache.resolve("org/example/demo/1.0.0/demo-1.0.0.jar")));
	}

	@Test
	void missingJarExplainsPomOnlyArtifacts() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> repository.jar(demo, "9.9"));
		assertTrue(e.getMessage().contains("pom-only"), e.getMessage());
	}

	@ParameterizedTest
	@ValueSource(strings = { "../etc", "a/b", "", " ", "x y", "..", "a..b", "a:b" })
	void rejectsCoordinatesThatCouldEscapeTheRepository(String bad) {
		assertThrows(IllegalArgumentException.class, () -> new Coordinates(bad, "demo"));
		assertThrows(IllegalArgumentException.class, () -> new Coordinates("org.example", bad));
		assertThrows(IllegalArgumentException.class, () -> Coordinates.requireVersion(bad));
	}

	@Test
	void parsesGroupColonArtifact() {
		Coordinates parsed = Coordinates.parse("com.google.guava:guava");
		assertEquals("com/google/guava/guava", parsed.path());
		assertThrows(IllegalArgumentException.class, () -> Coordinates.parse("guava"));
		assertThrows(IllegalArgumentException.class, () -> Coordinates.parse("a:b:c"));
	}

	@ParameterizedTest
	@CsvSource({ "33.4.0-jre, false", "33.4.0-android, false", "2.17.0, false", "5.3.39.Final, false",
			"1.0-release, false", "2.0.0-RC1, true", "6.0.0-M1, true", "3.0.0-beta-2, true", "1.0-SNAPSHOT, true",
			"2.0b1, true", "1.0.0-alpha, true", "21-ea, true", "4.0.0-milestone-3, true", "7.0-preview, true",
			"1.0-b, false" })
	void detectsPreReleases(String version, boolean expected) {
		assertEquals(expected, MavenRepository.isPreRelease(version), version);
	}

}
