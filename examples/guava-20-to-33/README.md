# Guava 20.0 → 33.8.0-jre

`Demo.java` was compiled against Guava 20.0, then checked with:

```bash
javac -d classes -cp guava-20.0.jar Demo.java
java -jar upgrade-impact-mcp.jar check --project classes \
  --artifact com.google.guava:guava --from 20.0 --to 33.8.0-jre
```

`report.md` is the output. For comparison, compiling `Demo.java` against 33.8.0-jre gives
errors on lines 28, 32, 40, 44 and 53 and a deprecation warning on line 67: the same places.
