package io.github.sytbiu.upgradeimpact.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.sytbiu.upgradeimpact.bytecode.ClassIndex;
import io.github.sytbiu.upgradeimpact.check.Issue.Severity;
import io.github.sytbiu.upgradeimpact.scan.UsageScanner;
import io.github.sytbiu.upgradeimpact.testutil.TestJava;

/**
 * Builds two versions of a small library and a project compiled against the first, then checks
 * the upgrade. Every expected change is listed, and so is every change that must NOT be reported.
 */
public class CompatibilityCheckerTest {

	@TempDir
	static Path work;

	static Report report;

	static final Map<String, String> LIB_V1 = Map.ofEntries(Map.entry("lib/Api.java", """
			package lib;
			public class Api {
			    public Api() {}
			    public Api(String s) {}
			    public String greet(String name) { return name; }
			    public int count() { return 1; }
			    public static Api create() { return new Api(); }
			    public void protectedLater() {}
			    public void deprecateLater() {}
			    public void unchanged() {}
			    public int field = 1;
			    public String mutable;
			}
			"""), Map.entry("lib/Base.java", """
			package lib;
			public class Base {
			    public void inherited() {}
			    public void hook() {}
			}
			"""), Map.entry("lib/Child.java", """
			package lib;
			public class Child extends Base {}
			"""), Map.entry("lib/Moving.java", """
			package lib;
			public class Moving {
			    public String where() { return "here"; }
			}
			"""), Map.entry("lib/MovingBase.java", """
			package lib;
			public class MovingBase {}
			"""), Map.entry("lib/Removed.java", """
			package lib;
			public class Removed {}
			"""), Map.entry("lib/Extendable.java", """
			package lib;
			public class Extendable { public void work() {} }
			"""), Map.entry("lib/Template.java", """
			package lib;
			public abstract class Template {
			    public abstract void step();
			    public void customize() {}
			}
			"""), Map.entry("lib/Listener.java", """
			package lib;
			public interface Listener { void onEvent(String event); }
			"""), Map.entry("lib/Shape.java", """
			package lib;
			public interface Shape { double area(); }
			"""), Map.entry("lib/Concrete.java", """
			package lib;
			public class Concrete { public Concrete() {} }
			"""));

	static final Map<String, String> LIB_V2 = Map.ofEntries(Map.entry("lib/Api.java", """
			package lib;
			public class Api {
			    public Api() {}
			    public String greet(CharSequence name) { return name.toString(); }
			    public long count() { return 1L; }
			    public Api create() { return new Api(); }
			    protected void protectedLater() {}
			    @Deprecated public void deprecateLater() {}
			    public void unchanged() {}
			    public final String mutable = "fixed";
			}
			"""), Map.entry("lib/Base.java", """
			package lib;
			public class Base {
			    public void inherited() {}
			}
			"""), Map.entry("lib/Child.java", """
			package lib;
			public class Child extends Base {}
			"""), Map.entry("lib/Moving.java", """
			package lib;
			public class Moving extends MovingBase {}
			"""), Map.entry("lib/MovingBase.java", """
			package lib;
			public class MovingBase {
			    public String where() { return "moved"; }
			}
			"""), Map.entry("lib/Extendable.java", """
			package lib;
			public final class Extendable { public void work() {} }
			"""), Map.entry("lib/Template.java", """
			package lib;
			public abstract class Template {
			    public abstract void step();
			    public abstract void finish();
			    public final void customize() {}
			}
			"""), Map.entry("lib/Listener.java", """
			package lib;
			public interface Listener {
			    void onEvent(String event);
			    void onClose();
			}
			"""), Map.entry("lib/Shape.java", """
			package lib;
			public interface Shape {
			    double area();
			    default String describe() { return "shape"; }
			}
			"""), Map.entry("lib/Concrete.java", """
			package lib;
			public abstract class Concrete { public Concrete() {} }
			"""));

	static final Map<String, String> APP = Map.ofEntries(Map.entry("app/App.java", """
			package app;
			import lib.*;
			import java.util.ArrayList;
			import java.util.List;
			public class App {
			    public void run() {
			        Api api = new Api();
			        api.greet("x");
			        int c = api.count();
			        Api.create();
			        new Child().inherited();
			        new Moving().where();
			        int f = api.field;
			        api.mutable = "y";
			        api.protectedLater();
			        api.deprecateLater();
			        api.unchanged();
			        Object r = new Removed();
			        new Api("s");
			        Object k = new Concrete();
			        List<String> list = new ArrayList<>();
			        list.add("plain JDK use, never reported");
			    }
			}
			"""), Map.entry("app/MyExt.java", """
			package app;
			public class MyExt extends lib.Extendable {}
			"""), Map.entry("app/MyTemplate.java", """
			package app;
			public class MyTemplate extends lib.Template {
			    public MyTemplate() { super(); }
			    @Override public void step() {}
			    @Override public void customize() {}
			}
			"""), Map.entry("app/MyListener.java", """
			package app;
			public class MyListener implements lib.Listener {
			    @Override public void onEvent(String event) {}
			}
			"""), Map.entry("app/MyShape.java", """
			package app;
			public class MyShape implements lib.Shape {
			    @Override public double area() { return 1.0; }
			}
			"""), Map.entry("app/MyBase.java", """
			package app;
			public class MyBase extends lib.Base {
			    @Override public void hook() {}
			}
			"""), Map.entry("app/MyConcrete.java", """
			package app;
			public class MyConcrete extends lib.Concrete {
			    public MyConcrete() { super(); }
			}
			"""));

	public static Map<String, String> libV1() {
		return LIB_V1;
	}

	public static Map<String, String> libV2() {
		return LIB_V2;
	}

	public static Map<String, String> app() {
		return APP;
	}

	@BeforeAll
	static void buildAndCheck() {
		Path v1 = TestJava.compile(work, "lib-v1", LIB_V1);
		Path v2 = TestJava.compile(work, "lib-v2", LIB_V2);
		Path v1Jar = TestJava.jar(v1, work.resolve("lib-1.0.jar"));
		Path v2Jar = TestJava.jar(v2, work.resolve("lib-2.0.jar"));
		Path app = TestJava.compile(work, "app", APP, v1Jar);
		report = CompatibilityChecker.check("test:lib", "1.0", "2.0", UsageScanner.scan(app),
				ClassIndex.readJar(v1Jar), ClassIndex.readJar(v2Jar), 10);
	}

	private static Issue issue(String category, String symbolPart) {
		return report.issues()
			.stream()
			.filter(i -> i.category().equals(category) && i.symbol().contains(symbolPart))
			.findFirst()
			.orElseThrow(() -> new AssertionError("Expected " + category + " for " + symbolPart + " in:\n"
					+ report.toMarkdown()));
	}

	private static boolean mentions(String symbolPart) {
		return report.issues().stream().anyMatch(i -> i.symbol().contains(symbolPart));
	}

	@Test
	void methodWithChangedParameterTypeIsBreakingAndSuggestsTheNewOverload() {
		Issue issue = issue("METHOD_REMOVED", "lib.Api.greet(java.lang.String)");
		assertEquals(Severity.BREAKING, issue.severity());
		assertNotNull(issue.hint());
		assertTrue(issue.hint().contains("greet(java.lang.CharSequence)"), issue.hint());
	}

	@Test
	void changedReturnTypeIsBreaking() {
		assertEquals(Severity.BREAKING, issue("METHOD_REMOVED", "int lib.Api.count()").severity());
	}

	@Test
	void staticToInstanceIsBreaking() {
		Issue issue = issue("METHOD_STATIC_CHANGED", "lib.Api.create()");
		assertTrue(issue.message().contains("instance method"), issue.message());
	}

	@Test
	void removedConstructorIsBreaking() {
		issue("CONSTRUCTOR_REMOVED", "new lib.Api(java.lang.String)");
	}

	@Test
	void removedFieldIsBreaking() {
		issue("FIELD_REMOVED", "lib.Api.field");
	}

	@Test
	void writingAFieldThatBecameFinalIsBreaking() {
		issue("FIELD_MADE_FINAL", "lib.Api.mutable");
	}

	@Test
	void reducedVisibilityIsBreaking() {
		issue("METHOD_VISIBILITY_REDUCED", "lib.Api.protectedLater()");
	}

	@Test
	void newlyDeprecatedMethodIsInfo() {
		assertEquals(Severity.INFO, issue("METHOD_DEPRECATED", "lib.Api.deprecateLater()").severity());
	}

	@Test
	void removedClassIsBreaking() {
		issue("CLASS_REMOVED", "lib.Removed");
	}

	@Test
	void extendingAClassThatBecameFinalIsBreaking() {
		issue("CLASS_MADE_FINAL", "lib.Extendable");
	}

	@Test
	void overridingAMethodThatBecameFinalIsBreaking() {
		issue("METHOD_MADE_FINAL", "lib.Template.customize()");
	}

	@Test
	void newAbstractMethodsInSuperclassAndInterfaceAreBreaking() {
		issue("ABSTRACT_METHOD_ADDED", "lib.Template.finish()");
		issue("ABSTRACT_METHOD_ADDED", "lib.Listener.onClose()");
	}

	@Test
	void instantiatingAClassThatBecameAbstractIsBreaking() {
		Issue issue = issue("CLASS_MADE_ABSTRACT", "lib.Concrete");
		// Only App's "new Concrete()" counts; MyConcrete's super() call is still fine.
		assertEquals(1, issue.usageCount(), issue.usages().toString());
		assertEquals("app/App", issue.usages().get(0).className());
	}

	@Test
	void overrideOfARemovedMethodIsAWarning() {
		assertEquals(Severity.WARNING, issue("OVERRIDE_LOST", "lib.Base.hook()").severity());
	}

	@Test
	void usagesPointAtTheSourceLine() {
		Issue issue = issue("METHOD_REMOVED", "lib.Api.greet(java.lang.String)");
		assertEquals(1, issue.usageCount());
		assertEquals("app/App", issue.usages().get(0).className());
		assertEquals("run", issue.usages().get(0).member());
		assertEquals(8, issue.usages().get(0).line());
	}

	@Test
	void changesThatStillLinkAreNotReported() {
		// Method moved up to a new superclass: still resolves.
		assertFalse(mentions("where()"), report.toMarkdown());
		// Inherited method used through a subclass: unchanged.
		assertFalse(mentions("inherited()"), report.toMarkdown());
		// New default method on an interface the project implements: nothing to implement.
		assertFalse(mentions("describe()"), report.toMarkdown());
		assertFalse(mentions("Shape"), report.toMarkdown());
		assertFalse(mentions("unchanged()"), report.toMarkdown());
		// JDK types are never reported.
		assertFalse(mentions("java.util"), report.toMarkdown());
	}

	@Test
	void exactlyTheExpectedIssuesAreReported() {
		List<String> categories = report.issues().stream().map(i -> i.category() + " " + i.symbol()).sorted().toList();
		assertEquals(List.of(
				"ABSTRACT_METHOD_ADDED void lib.Listener.onClose()",
				"ABSTRACT_METHOD_ADDED void lib.Template.finish()",
				"CLASS_MADE_ABSTRACT lib.Concrete",
				"CLASS_MADE_FINAL lib.Extendable",
				"CLASS_REMOVED lib.Removed",
				"CONSTRUCTOR_REMOVED new lib.Api(java.lang.String)",
				"FIELD_MADE_FINAL lib.Api.mutable : java.lang.String",
				"FIELD_REMOVED lib.Api.field : int",
				"METHOD_DEPRECATED void lib.Api.deprecateLater()",
				"METHOD_MADE_FINAL void lib.Template.customize()",
				"METHOD_REMOVED int lib.Api.count()",
				"METHOD_REMOVED java.lang.String lib.Api.greet(java.lang.String)",
				"METHOD_STATIC_CHANGED lib.Api lib.Api.create()",
				"METHOD_VISIBILITY_REDUCED void lib.Api.protectedLater()",
				"OVERRIDE_LOST void lib.Base.hook()"), categories, report.toMarkdown());
		assertTrue(report.hasBreakingChanges());
		assertEquals(7, report.projectClasses());
		assertEquals(0, report.unverifiedReferences());
	}

	@Test
	void sameVersionOnBothSidesReportsNothing(@TempDir Path dir) {
		Path v1 = TestJava.compile(dir, "lib", LIB_V1);
		Path jar = TestJava.jar(v1, dir.resolve("lib.jar"));
		Path app = TestJava.compile(dir, "app", APP, jar);
		ClassIndex library = ClassIndex.readJar(jar);
		Report same = CompatibilityChecker.check("test:lib", "1.0", "1.0", UsageScanner.scan(app), library, library,
				5);
		assertTrue(same.issues().isEmpty(), same.toMarkdown());
		assertTrue(same.dependencyReferences() > 0);
		assertTrue(same.verdict().startsWith("Every API"), same.verdict());
	}

	@Test
	void projectThatDoesNotUseTheLibrarySaysSo(@TempDir Path dir) {
		Path lib = TestJava.compile(dir, "lib", LIB_V1);
		Path app = TestJava.compile(dir, "app", Map.of("app/Plain.java", """
				package app;
				public class Plain { public String hi() { return String.valueOf(42); } }
				"""));
		ClassIndex library = ClassIndex.read(lib);
		Report none = CompatibilityChecker.check("test:lib", "1.0", "2.0", UsageScanner.scan(app), library, library,
				5);
		assertEquals(0, none.dependencyReferences());
		assertTrue(none.verdict().contains("does not reference"), none.verdict());
	}

	@Test
	void markdownListsEverySectionAndUsage() {
		String markdown = report.toMarkdown();
		assertTrue(markdown.startsWith("## test:lib 1.0 → 2.0"), markdown);
		assertTrue(markdown.contains("### Breaking"));
		assertTrue(markdown.contains("### Warnings"));
		assertTrue(markdown.contains("### Newly deprecated"));
		assertTrue(markdown.contains("used in app.App.run (line 8)"), markdown);
		Map<String, Object> map = report.toMap();
		assertEquals(report.issues().size(), ((List<?>) map.get("issues")).size());
		assertEquals(report.issues().stream().filter(i -> i.severity() == Severity.BREAKING).count(),
				map.get("breaking"));
		String categories = report.issues().stream().map(Issue::category).collect(Collectors.joining(","));
		assertFalse(categories.contains("NOT_IN_EITHER_VERSION"), categories);
	}

	@Test
	void staticMethodMovedToAnotherClassIsSuggested(@TempDir Path dir) {
		Path v1 = TestJava.jar(TestJava.compile(dir, "u1", Map.of("u/Objects.java", """
				package u;
				public final class Objects {
				    public static <T> T firstNonNull(T a, T b) { return a != null ? a : b; }
				}
				""")), dir.resolve("u1.jar"));
		Path v2 = TestJava.jar(TestJava.compile(dir, "u2", Map.of("u/Objects.java", """
				package u;
				public final class Objects {}
				""", "u/MoreObjects.java", """
				package u;
				public final class MoreObjects {
				    public static <T> T firstNonNull(T a, T b) { return a != null ? a : b; }
				}
				""")), dir.resolve("u2.jar"));
		Path app = TestJava.compile(dir, "uapp", Map.of("app/Use.java", """
				package app;
				public class Use { String pick(String s) { return u.Objects.firstNonNull(s, "x"); } }
				"""), v1);
		Report moved = CompatibilityChecker.check("test:u", "1", "2", UsageScanner.scan(app), ClassIndex.readJar(v1),
				ClassIndex.readJar(v2), 5);
		assertEquals(1, moved.issues().size(), moved.toMarkdown());
		Issue issue = moved.issues().get(0);
		assertEquals("METHOD_REMOVED", issue.category());
		assertTrue(issue.hint().contains("u.MoreObjects.firstNonNull(java.lang.Object, java.lang.Object)"),
				issue.hint());
	}

	@Test
	void privateConstructorIsWordedAsAConstructor(@TempDir Path dir) {
		Path v1 = TestJava.jar(TestJava.compile(dir, "p1", Map.of("p/Limiter.java", """
				package p;
				public class Limiter { public Limiter(int n) {} }
				""")), dir.resolve("p1.jar"));
		Path v2 = TestJava.jar(TestJava.compile(dir, "p2", Map.of("p/Limiter.java", """
				package p;
				public class Limiter {
				    private Limiter(int n) {}
				    public static Limiter create(int n) { return new Limiter(n); }
				}
				""")), dir.resolve("p2.jar"));
		Path app = TestJava.compile(dir, "papp", Map.of("app/Use.java", """
				package app;
				public class Use { Object make() { return new p.Limiter(3); } }
				"""), v1);
		Report report = CompatibilityChecker.check("test:p", "1", "2", UsageScanner.scan(app),
				ClassIndex.readJar(v1), ClassIndex.readJar(v2), 5);
		assertEquals(1, report.issues().size(), report.toMarkdown());
		assertEquals("This constructor is private in 2, so your code can no longer use it.",
				report.issues().get(0).message());
	}

}
