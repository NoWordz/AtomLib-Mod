// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.natives;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

final class NativeDownload {
    private static final Duration IDLE_TIMEOUT = Duration.ofSeconds(15);
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    void fetch(URI uri, Path target, long size, long deadline) throws IOException, InterruptedException {
        URI source = uri;
        var activity = new AtomicLong(System.nanoTime());
        try (var body = new BoundedFile(target, size, activity)) {
            while (true) {
                // await enforces both idle and total deadlines, including response headers.
                // A request timeout would also abort healthy long transfers on newer JDKs.
                var request = HttpRequest.newBuilder(uri).GET().build();
                boolean releaseSource = uri.equals(source);
                var transfer = client.sendAsync(request, response -> {
                    if (response.statusCode() == 302 && releaseSource) {
                        return HttpResponse.BodySubscribers.replacing(null);
                    }
                    if (response.statusCode() != 200) {
                        throw new UncheckedIOException(new IOException("HTTP " + response.statusCode()));
                    }
                    if (response.headers().firstValueAsLong("Content-Length").orElse(size) != size) {
                        throw new UncheckedIOException(new IOException("Unexpected download length"));
                    }
                    activity.set(System.nanoTime());
                    return body;
                });
                HttpResponse<Void> response;
                try {
                    response = await(transfer, activity, deadline);
                } finally {
                    transfer.cancel(true);
                }
                if (response.statusCode() == 200) return;
                uri = releaseAssetRedirect(source, response.headers().firstValue("Location").orElse(""));
                if (uri == null) throw new IOException("HTTP 302 from native source");
                // The validated redirect is progress. The absolute attempt deadline still applies.
                activity.set(System.nanoTime());
            }
        }
    }

    static URI releaseAssetRedirect(URI source, String location) {
        if (!isHttpsHost(source, "github.com")) return null;
        String path = source.getRawPath();
        if (!path.startsWith("/NoWordz/AtomLib-Mod/releases/download/") &&
                !path.startsWith("/HumbleUI/Skija/releases/download/")) return null;
        try {
            URI target = URI.create(location);
            return isHttpsHost(target, "release-assets.githubusercontent.com") ? target : null;
        } catch (IllegalArgumentException invalidLocation) {
            return null;
        }
    }

    private static boolean isHttpsHost(URI uri, String host) {
        return "https".equalsIgnoreCase(uri.getScheme()) && host.equalsIgnoreCase(uri.getHost())
                && uri.getUserInfo() == null && uri.getPort() == -1 && uri.getFragment() == null;
    }

    private static <T> T await(CompletableFuture<T> transfer, AtomicLong activity, long deadline)
            throws IOException, InterruptedException {
        try {
            while (true) {
                long now = System.nanoTime();
                long timeLeft = deadline - now;
                if (timeLeft <= 0) throw new IOException("Native download timed out");
                long idleLeft = activity.get() + IDLE_TIMEOUT.toNanos() - now;
                if (idleLeft <= 0) throw new IOException("Native download stalled");
                try {
                    return transfer.get(Math.min(timeLeft, idleLeft), TimeUnit.NANOSECONDS);
                } catch (TimeoutException ignored) {
                    // Progress after get() began may have extended the idle deadline.
                }
            }
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof UncheckedIOException wrapped) throw wrapped.getCause();
            String detail = cause.getMessage();
            if (detail == null || detail.isBlank()) detail = cause.getClass().getSimpleName();
            throw new IOException(detail, cause);
        }
    }

    private static final class BoundedFile implements HttpResponse.BodySubscriber<Void>, AutoCloseable {
        private final CompletableFuture<Void> body = new CompletableFuture<>();
        private final FileChannel file;
        private final AtomicLong activity;
        private long remaining;
        private Flow.Subscription subscription;

        private BoundedFile(Path target, long size, AtomicLong activity) throws IOException {
            file = FileChannel.open(target, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            remaining = size;
            this.activity = activity;
        }

        @Override public CompletionStage<Void> getBody() { return body; }
        @Override public synchronized void onSubscribe(Flow.Subscription subscription) {
            if (body.isDone()) {
                subscription.cancel();
                return;
            }
            this.subscription = subscription;
            subscription.request(1);
        }
        @Override public synchronized void onNext(List<ByteBuffer> buffers) {
            if (body.isDone()) return;
            try {
                for (ByteBuffer buffer : buffers) {
                    int bytes = buffer.remaining();
                    if (bytes > remaining) throw new IOException("Native download exceeds its expected length");
                    remaining -= bytes;
                    if (bytes > 0) activity.set(System.nanoTime());
                    while (buffer.hasRemaining()) file.write(buffer);
                }
                subscription.request(1);
            } catch (IOException error) {
                subscription.cancel();
                onError(error);
            }
        }
        @Override public synchronized void onError(Throwable error) {
            body.completeExceptionally(error);
        }
        @Override public synchronized void onComplete() {
            if (remaining == 0) body.complete(null);
            else onError(new IOException("Native download ended early"));
        }
        @Override public synchronized void close() throws IOException {
            // Prevent writes from a cancelled response after the caller deletes the temporary file.
            body.cancel(false);
            file.close();
        }
    }
}
