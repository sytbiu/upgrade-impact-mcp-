# upgrade-impact-mcp

[![CI](https://github.com/sytbiu/upgrade-impact-mcp-/actions/workflows/ci.yml/badge.svg)](https://github.com/sytbiu/upgrade-impact-mcp-/actions/workflows/ci.yml)

English | [简体中文](README.zh-CN.md)

**Will upgrading this dependency break my Java code?** An [MCP](https://modelcontextprotocol.io) server that answers that question for your own project, not for the library in general.

Version checkers tell an AI agent which version is newest. API-diff tools list everything that changed in a library. Neither says whether *your* code still works. This server reads your compiled classes, finds every class, method and field you use from one Maven dependency, and checks each of them against the target version with the JVM's own linking rules. You get the short list of things that will actually break, with the file, method and line where each one is used.

```text
## com.google.guava:guava 20.0 → 33.8.0-jre

Upgrading com.google.guava:guava from 20.0 to 33.8.0-jre breaks 6 APIs your code uses.

### Breaking

- **Objects.toStringHelper(Object)**: This method is gone in 33.8.0-jre. A public static method
  with this name exists on another class in 33.8.0-jre: MoreObjects.toStringHelper(Object) …
  - used in demo.Demo.toString (line 28)
- **Futures.addCallback(ListenableFuture, FutureCallback)**: This method is gone in 33.8.0-jre.
  Still there with the same name: Futures.addCallback(ListenableFuture, FutureCallback, Executor).
  - used in demo.Demo.log (line 53)
…
### Newly deprecated

- **Files.toString(File, Charset)**: This method is deprecated in 33.8.0-jre.
  - used in demo.Demo.read (line 67)
```

(Shortened; the real report uses fully qualified names. The full report and the code it was run on are in [`examples/guava-20-to-33`](examples/guava-20-to-33).)

## Tools

| Tool | What it does |
| --- | --- |
| `check_dependency_upgrade` | Scans your compiled classes (`target/classes`, `build/classes/java/main`, or a jar) and checks every use of one dependency against the target version. |
| `list_versions` | Lists the versions of an artifact on Maven Central, newest first, with pre-releases marked. |
| `describe_class` | Shows the exact public and protected API of one class in one version, read from the published jar, with deprecation marks. Useful so the agent writes code against methods that really exist. |

All three are read-only. Jars are downloaded from Maven Central over HTTPS, checked against the published SHA-1, and cached in `~/.cache/upgrade-impact-mcp`.

### What `check_dependency_upgrade` reports

**Breaking** (your code no longer compiles against the new version, and fails at run time when it reaches that spot):

- class removed (and a class with the same name elsewhere, if there is one)
- method or constructor removed, or its parameter or return types changed (with the overloads that are left, or a static method of the same name on another class)
- field removed or its type changed
- method or field switched between static and instance
- class became an interface or the other way round
- class, method, constructor or field no longer accessible from your code
- field you assign became `final`
- class you extend became `final`, or a method you override became `final`
- class you instantiate became `abstract`
- new abstract methods in a class you extend or an interface you implement

**Warnings**:

- your method overrode a library method that is gone, so the library will no longer call it (it still compiles if you dropped `@Override`)
- a reference that exists in neither version (your code was probably compiled against a third version)

**Newly deprecated**: classes, methods and fields you use that the new version marks `@Deprecated`.

Things that look like changes but still link are **not** reported: a method that moved to a superclass, a method turned into an interface `default` method, new default methods on interfaces you implement, new overloads, and anything you don't use.

## How well does it work?

The check was compared with the Java compiler on real code:

- **Guava 20.0 → 33.8.0-jre**, on a small class that uses `Objects.toStringHelper`, `Objects.firstNonNull`, `MoreExecutors.sameThreadExecutor`, and the two-argument `Futures.transform` and `Futures.addCallback`. Recompiling it against 33.8.0-jre gives five compiler errors, on lines 28, 32, 40, 44 and 53, and one deprecation warning on line 67. The tool reports exactly those places, plus the removed `Objects.ToStringHelper` class behind the line-28 error.
- **[guava-retrying](https://github.com/rholder/guava-retrying) 2.0.0** (a real library compiled against old Guava), checked for an upgrade to Guava 33.8.0-jre: the tool finds the removed `SimpleTimeLimiter()` constructor, the now-private `SimpleTimeLimiter(ExecutorService)` constructor, and the removed four-argument `TimeLimiter.callWithTimeout`. At run time these surface as `NoSuchMethodError` and `IllegalAccessError` as soon as that code runs.
- **Guava 33.0.0-jre → 33.8.0-jre** on modern code (cache, futures with executors, `ForwardingList` subclass, event bus) and **jackson-databind 2.12.7.1 → 2.18.2** on typical `ObjectMapper`/`JsonNode` code: no issues reported, which matches the compiler.

The unit tests build two versions of a small library and a project compiled against the first, and check that every kind of change above is reported, and that moved methods, inherited methods, new default methods and JDK types are not.

## Install

Requires Java 17 or newer.

```bash
git clone https://github.com/sytbiu/upgrade-impact-mcp-.git upgrade-impact-mcp
cd upgrade-impact-mcp
mvn -B package
# the server is target/upgrade-impact-mcp-0.1.0-SNAPSHOT.jar
```

### Claude Code

```bash
claude mcp add upgrade-impact -- java -jar /absolute/path/to/upgrade-impact-mcp-0.1.0-SNAPSHOT.jar
```

### Claude Desktop, Cursor and other MCP clients

```json
{
  "mcpServers": {
    "upgrade-impact": {
      "command": "java",
      "args": ["-jar", "/absolute/path/to/upgrade-impact-mcp-0.1.0-SNAPSHOT.jar"]
    }
  }
}
```

Then build your project and ask, for example: *"My project uses Guava 20.0. Can I upgrade to the latest version? The classes are in /work/app/target/classes."*

### Settings

| Environment variable | Default | Meaning |
| --- | --- | --- |
| `UPGRADE_IMPACT_MAVEN_REPO` | `https://repo.maven.apache.org/maven2/` | Maven repository to read from (for example a company mirror). |
| `UPGRADE_IMPACT_CACHE` | `~/.cache/upgrade-impact-mcp` | Where downloaded jars are kept. |

## Command line

The same check runs without an AI client, for example in CI:

```bash
java -jar upgrade-impact-mcp.jar check \
  --project target/classes \
  --artifact com.google.guava:guava \
  --from 20.0 --to 33.8.0-jre
```

It prints the Markdown report and exits with `1` when something breaks, `0` when nothing does, and `2` on a usage or download error.

## Limitations

- **Compile your project first.** The server reads bytecode, not source.
- **One dependency at a time.** References that go through classes of *other* libraries (for example jackson-databind classes extending jackson-core ones) cannot always be followed; they are counted as "could not be checked" instead of being guessed.
- **Compile-time constants** (`static final` primitives and strings) are copied into your classes by `javac`, so a changed constant value is not visible.
- **Generics, annotations and reflection** are not checked: a changed generic type argument, an annotation that disappeared, or a class loaded by name can still change behavior.
- **Behavior** is not checked: a method that still exists but does something different is not reported.
- Only the main jar of each version is compared; transitive dependency changes are not.

## How it works

1. [ASM](https://asm.ow2.io) reads your classes and records every reference the JVM would resolve: method and field instructions, `new`, casts, `instanceof`, `catch`, method references, superclasses, interfaces and the types in your signatures, with the source line of each.
2. Both versions of the dependency are downloaded and indexed (classes, members, access flags, deprecation).
3. Each reference is resolved in both versions with the JVM's method and field resolution rules (JVMS §5.4.3), so a method that moved up the hierarchy or into a default method still counts as present. Classes you extend or implement are checked for new abstract methods, final methods you override, and overrides that no longer override anything.
4. Problems are grouped by API, with the places in your code where each is used.

Built on the official [MCP Java SDK](https://github.com/modelcontextprotocol/java-sdk).

## How this was built

This project was written with AI assistance (Claude). Its behavior is pinned down by the unit tests, and the Guava example in [`examples/`](examples/guava-20-to-33) was checked against the errors `javac` reports for the same upgrade. Bug reports with a small reproducing project are very welcome.

## License

[MIT](LICENSE)
