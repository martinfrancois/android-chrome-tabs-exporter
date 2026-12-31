package com.github.martinfrancois;

import com.github.martinfrancois.testsupport.CapturedConsole;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdbDownloadTest {
    @TempDir Path tempDir;
    private HttpServer server;
    private URI uri;
    private final CountDownLatch stalled = new CountDownLatch(1);
    private final CountDownLatch releaseServer = new CountDownLatch(1);

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/tools.zip");
        server.start();
    }

    @AfterEach
    void stopServer() {
        releaseServer.countDown();
        server.stop(0);
    }

    @Test
    void followsRedirectAndRejectsNon200BeforeExtraction() {
        server.createContext("/tools.zip", exchange -> {
            exchange.getResponseHeaders().add("Location", "/mirror");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/mirror", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });

        assertThatThrownBy(() -> new AdbHandler(new CapturedConsole(), uri, Duration.ofSeconds(5), tempDir))
                .isInstanceOf(UncheckedIOException.class).hasMessageContaining("204");
        assertThat(tempDir).isEmptyDirectory();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void timesOutBeforeHeadersAndDuringTheBody(boolean startBody) {
        stallDownload(startBody);

        assertThatThrownBy(() -> new AdbHandler(new CapturedConsole(), uri, Duration.ofSeconds(1), tempDir))
                .hasCauseInstanceOf(HttpTimeoutException.class);
        assertThat(stalled.getCount()).isZero();
        assertThat(tempDir).isEmptyDirectory();
    }

    @Test
    void interruptStopsDownloadAndRestoresInterruptFlag() throws Exception {
        stallDownload(true);
        var download = new FutureTask<>(() -> {
            assertThatThrownBy(() -> new AdbHandler(new CapturedConsole(), uri, Duration.ofMinutes(1), tempDir))
                    .hasCauseInstanceOf(InterruptedException.class);
            return Thread.currentThread().isInterrupted();
        });
        Thread worker = Thread.ofPlatform().daemon().start(download);
        assertThat(stalled.await(5, SECONDS)).isTrue();
        worker.interrupt();

        assertThat(download.get(5, SECONDS)).isTrue();
        assertThat(tempDir).isEmptyDirectory();
    }

    private void stallDownload(boolean startBody) {
        server.createContext("/tools.zip", exchange -> {
            try (exchange) {
                if (startBody) {
                    exchange.sendResponseHeaders(200, 2);
                    exchange.getResponseBody().write(1);
                    exchange.getResponseBody().flush();
                }
                stalled.countDown();
                releaseServer.await(10, SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }
}
