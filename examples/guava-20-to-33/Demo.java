package demo;

import com.google.common.base.Function;
import com.google.common.base.Objects;
import com.google.common.base.Preconditions;
import com.google.common.base.Strings;
import com.google.common.collect.ImmutableList;
import com.google.common.io.Files;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executor;

public class Demo {
    private final String name;

    public Demo(String name) {
        this.name = Preconditions.checkNotNull(name);
    }

    @Override
    public String toString() {
        return Objects.toStringHelper(this).add("name", name).toString();
    }

    public String displayName(String nickname) {
        return Objects.firstNonNull(Strings.emptyToNull(nickname), name);
    }

    public List<String> tags() {
        return ImmutableList.of("a", "b");
    }

    public Executor executor() {
        return MoreExecutors.sameThreadExecutor();
    }

    public ListenableFuture<Integer> length(ListenableFuture<String> text) {
        return Futures.transform(text, new Function<String, Integer>() {
            @Override
            public Integer apply(String s) {
                return s.length();
            }
        });
    }

    public void log(ListenableFuture<String> text) {
        Futures.addCallback(text, new FutureCallback<String>() {
            @Override
            public void onSuccess(String result) {
                System.out.println(result);
            }

            @Override
            public void onFailure(Throwable t) {
                t.printStackTrace();
            }
        });
    }

    public String read(File file) throws IOException {
        return Files.toString(file, StandardCharsets.UTF_8);
    }
}
