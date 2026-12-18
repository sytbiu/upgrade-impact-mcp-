## com.google.guava:guava 20.0 → 33.8.0-jre

Upgrading com.google.guava:guava from 20.0 to 33.8.0-jre breaks 6 APIs your code uses.

- Breaking: 6
- Warnings: 0
- Newly deprecated: 1
- Scanned 3 classes; 25 references into com.google.guava:guava

### Breaking

- **com.google.common.base.Objects.ToStringHelper**: This class is gone in 33.8.0-jre. A class with the same name exists in 33.8.0-jre: com.google.common.base.MoreObjects.ToStringHelper.
  - used in demo.Demo.toString (line 28)

- **com.google.common.base.Objects.ToStringHelper com.google.common.base.Objects.toStringHelper(java.lang.Object)**: This method is gone in 33.8.0-jre, or its parameter or return types changed. No method with this name is left on this type. A public static method with this name exists on another class in 33.8.0-jre: com.google.common.base.MoreObjects.ToStringHelper com.google.common.base.MoreObjects.toStringHelper(java.lang.Class); com.google.common.base.MoreObjects.ToStringHelper com.google.common.base.MoreObjects.toStringHelper(java.lang.Object); com.google.common.base.MoreObjects.ToStringHelper com.google.common.base.MoreObjects.toStringHelper(java.lang.String).
  - used in demo.Demo.toString (line 28)

- **com.google.common.util.concurrent.ListenableFuture com.google.common.util.concurrent.Futures.transform(com.google.common.util.concurrent.ListenableFuture, com.google.common.base.Function)**: This method is gone in 33.8.0-jre, or its parameter or return types changed. Still there with the same name: com.google.common.util.concurrent.ListenableFuture com.google.common.util.concurrent.Futures.transform(com.google.common.util.concurrent.ListenableFuture, com.google.common.base.Function, java.util.concurrent.Executor).
  - used in demo.Demo.length (line 44)

- **com.google.common.util.concurrent.ListeningExecutorService com.google.common.util.concurrent.MoreExecutors.sameThreadExecutor()**: This method is gone in 33.8.0-jre, or its parameter or return types changed. No method with this name is left on this type.
  - used in demo.Demo.executor (line 40)

- **java.lang.Object com.google.common.base.Objects.firstNonNull(java.lang.Object, java.lang.Object)**: This method is gone in 33.8.0-jre, or its parameter or return types changed. No method with this name is left on this type. A public static method with this name exists on another class in 33.8.0-jre: java.lang.Object com.google.common.base.MoreObjects.firstNonNull(java.lang.Object, java.lang.Object).
  - used in demo.Demo.displayName (line 32)

- **void com.google.common.util.concurrent.Futures.addCallback(com.google.common.util.concurrent.ListenableFuture, com.google.common.util.concurrent.FutureCallback)**: This method is gone in 33.8.0-jre, or its parameter or return types changed. Still there with the same name: void com.google.common.util.concurrent.Futures.addCallback(com.google.common.util.concurrent.ListenableFuture, com.google.common.util.concurrent.FutureCallback, java.util.concurrent.Executor).
  - used in demo.Demo.log (line 53)

### Newly deprecated

- **java.lang.String com.google.common.io.Files.toString(java.io.File, java.nio.charset.Charset)**: This method is deprecated in 33.8.0-jre.
  - used in demo.Demo.read (line 67)
