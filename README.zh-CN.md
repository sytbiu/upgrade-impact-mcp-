# upgrade-impact-mcp

[![CI](https://github.com/sytbiu/upgrade-impact-mcp-/actions/workflows/ci.yml/badge.svg)](https://github.com/sytbiu/upgrade-impact-mcp-/actions/workflows/ci.yml)

[English](README.md) | 简体中文

**升级这个依赖，会不会把我的 Java 代码搞坏？** 这是一个 [MCP](https://modelcontextprotocol.io) 服务器，针对的是你自己的项目，而不是笼统地评价这个库。

版本检查工具只告诉 AI 助手哪个版本最新，API 差异工具会把库里所有改动都列出来，但两者都回答不了“*你的*代码还能不能用”。这个服务器读取你编译好的类文件，找出你从某个 Maven 依赖里用到的每个类、方法和字段，再按 JVM 自己的链接规则，逐一对照目标版本检查。最后你拿到的是一份很短的清单：真正会坏的地方，以及每处在哪个文件、哪个方法、哪一行被用到。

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

（以上为节选，实际报告使用完整类名。完整报告和被检查的代码在 [`examples/guava-20-to-33`](examples/guava-20-to-33)。报告目前是英文。）

## 工具

| 工具 | 作用 |
| --- | --- |
| `check_dependency_upgrade` | 扫描你编译好的类（`target/classes`、`build/classes/java/main` 或一个 jar），把对某个依赖的每一处使用都对照目标版本检查。 |
| `list_versions` | 列出某个构件在 Maven Central 上的版本，最新的在前，预发布版本会标出来。 |
| `describe_class` | 从发布的 jar 里读出某个类在某个版本中确切的 public 和 protected API，并标出已弃用的成员。这样 AI 助手写代码时用的都是真实存在的方法。 |

三个工具都是只读的。jar 通过 HTTPS 从 Maven Central 下载，用官方发布的 SHA-1 校验，缓存在 `~/.cache/upgrade-impact-mcp`。

### `check_dependency_upgrade` 会报告什么

**会坏的**（你的代码在新版本下编译不过，运行到那里时也会出错）：

- 类被删除（如果别处有同名的类，会一并指出）
- 方法或构造器被删除，或者参数、返回类型变了（会列出剩下的重载，或另一个类上同名的静态方法）
- 字段被删除或类型变了
- 方法或字段在静态和实例之间切换
- 类变成了接口，或者反过来
- 类、方法、构造器或字段对你的代码不再可见
- 你赋值的字段变成了 `final`
- 你继承的类变成了 `final`，或者你重写的方法变成了 `final`
- 你实例化的类变成了 `abstract`
- 你继承的类或实现的接口新增了抽象方法

**警告**：

- 你的方法重写了一个已经不存在的库方法，库从此不会再调用它（如果你没写 `@Override`，代码仍能编译）
- 某个引用在两个版本里都不存在（你的代码可能是对着第三个版本编译的）

**新弃用**：你用到的、在新版本中被标为 `@Deprecated` 的类、方法和字段。

看起来像改动、但仍能正常链接的情况**不会**报告：方法挪到了父类、方法改成了接口的 `default` 方法、你实现的接口新增了 default 方法、新增了重载，以及你根本没用到的东西。

## 效果怎么样？

我们在真实代码上把检查结果和 Java 编译器做了对比：

- **Guava 20.0 → 33.8.0-jre**：一个小类用了 `Objects.toStringHelper`、`Objects.firstNonNull`、`MoreExecutors.sameThreadExecutor`，以及两个参数版本的 `Futures.transform` 和 `Futures.addCallback`。对着 33.8.0-jre 重新编译，会在第 28、32、40、44、53 行报 5 个错误，第 67 行报 1 个弃用警告。工具报告的正是这几处，另外还指出了第 28 行错误背后被删除的 `Objects.ToStringHelper` 类。
- **[guava-retrying](https://github.com/rholder/guava-retrying) 2.0.0**（一个对着旧版 Guava 编译的真实库），检查升级到 Guava 33.8.0-jre：工具找出了被删除的 `SimpleTimeLimiter()` 构造器、变成私有的 `SimpleTimeLimiter(ExecutorService)` 构造器，以及被删除的四参数 `TimeLimiter.callWithTimeout`。运行时，这些代码一执行就会抛出 `NoSuchMethodError` 和 `IllegalAccessError`。
- **Guava 33.0.0-jre → 33.8.0-jre**（现代写法：缓存、带 executor 的 future、`ForwardingList` 子类、事件总线）和 **jackson-databind 2.12.7.1 → 2.18.2**（常见的 `ObjectMapper`/`JsonNode` 代码）：没有报告任何问题，和编译器一致。

单元测试会构建一个小库的两个版本，以及一个对着第一个版本编译的项目，检查上面每一种改动都会被报告，而挪动过的方法、继承来的方法、新增的 default 方法和 JDK 类型都不会被误报。

## 安装

需要 Java 17 或更高版本。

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

### Claude Desktop、Cursor 和其他 MCP 客户端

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

然后先编译你的项目，再这样问：*“我的项目用的是 Guava 20.0，能升级到最新版吗？类文件在 /work/app/target/classes。”*

### 设置

| 环境变量 | 默认值 | 含义 |
| --- | --- | --- |
| `UPGRADE_IMPACT_MAVEN_REPO` | `https://repo.maven.apache.org/maven2/` | 从哪个 Maven 仓库读取（例如公司内部镜像）。 |
| `UPGRADE_IMPACT_CACHE` | `~/.cache/upgrade-impact-mcp` | 下载的 jar 存放位置。 |

## 命令行

不接 AI 客户端也能跑同样的检查，比如放进 CI：

```bash
java -jar upgrade-impact-mcp.jar check \
  --project target/classes \
  --artifact com.google.guava:guava \
  --from 20.0 --to 33.8.0-jre
```

它会输出 Markdown 报告；有东西会坏时退出码为 `1`，什么都不会坏时为 `0`，参数或下载出错时为 `2`。

## 局限

- **先编译项目。** 服务器读的是字节码，不是源码。
- **一次只查一个依赖。** 经过*其他*库的类的引用（例如 jackson-databind 的类继承 jackson-core 的类）不一定能追下去，这些会记为“无法检查”，而不是靠猜。
- **编译期常量**（`static final` 的基本类型和字符串）会被 `javac` 直接复制进你的类，所以常量值的变化看不到。
- **泛型、注解和反射**不检查：泛型参数变了、某个注解没了、按名字加载的类，都仍可能改变行为。
- **行为**不检查：方法还在但做的事变了，不会被报告。
- 只比较每个版本的主 jar，传递依赖的变化不比较。

## 原理

1. 用 [ASM](https://asm.ow2.io) 读取你的类，记录 JVM 会去解析的每一个引用：方法和字段指令、`new`、类型转换、`instanceof`、`catch`、方法引用、父类、接口以及签名中的类型，并带上每处的源码行号。
2. 下载依赖的两个版本并建立索引（类、成员、访问标志、弃用标记）。
3. 按 JVM 的方法和字段解析规则（JVMS §5.4.3）在两个版本中分别解析每个引用，所以挪到父类或改成 default 方法的方法仍算存在。对你继承或实现的类，还会检查新增的抽象方法、你重写了的 final 方法，以及已经不再重写任何东西的重写方法。
4. 问题按 API 分组，并列出你代码中用到每个 API 的位置。

基于官方的 [MCP Java SDK](https://github.com/modelcontextprotocol/java-sdk) 构建。

## 关于开发方式

这个项目是在 AI 辅助下（Claude）写成的。它的行为由单元测试约束，[`examples/`](examples/guava-20-to-33) 里的 Guava 例子也和 `javac` 对同一次升级报出的错误逐一核对过。欢迎附上能复现问题的小项目来报 bug。

## 许可证

[MIT](LICENSE)
