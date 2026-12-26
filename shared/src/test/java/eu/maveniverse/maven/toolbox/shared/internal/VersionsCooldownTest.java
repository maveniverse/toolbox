/*
 * Copyright (c) 2023-2024 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.toolbox.shared.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;
import eu.maveniverse.maven.mima.context.Context;
import eu.maveniverse.maven.mima.context.ContextOverrides;
import eu.maveniverse.maven.mima.context.Runtimes;
import eu.maveniverse.maven.toolbox.shared.ArtifactVersionSelector;
import eu.maveniverse.maven.toolbox.shared.output.NopOutput;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.version.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Remote repository has g:a versions 1, 2 (published a year ago) and 3 (published now).
 */
public class VersionsCooldownTest {
    private static final Duration COOLDOWN = Duration.ofDays(7);

    @TempDir
    Path tempDir;

    private final AtomicInteger artifactRequests = new AtomicInteger();
    private HttpServer server;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] body = new byte[0];
            int status = 200;
            if (path.equals("/g/a/maven-metadata.xml")) {
                body = ("<metadata><groupId>g</groupId><artifactId>a</artifactId><versioning><versions>"
                                + "<version>1</version><version>2</version><version>3</version>"
                                + "</versions></versioning></metadata>")
                        .getBytes(StandardCharsets.UTF_8);
            } else if (path.matches("/g/a/[123]/a-[123]\\.jar")) {
                artifactRequests.incrementAndGet();
                ZonedDateTime published = ZonedDateTime.now(ZoneOffset.UTC).minusDays(path.contains("/3/") ? 0 : 365);
                exchange.getResponseHeaders()
                        .add("Last-Modified", DateTimeFormatter.RFC_1123_DATE_TIME.format(published));
            } else {
                status = 404;
            }
            boolean noBody = body.length == 0 || "HEAD".equals(exchange.getRequestMethod());
            exchange.sendResponseHeaders(status, noBody ? -1 : body.length);
            if (!noBody) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private Context context(boolean offline) {
        return Runtimes.INSTANCE
                .getRuntime()
                .create(ContextOverrides.create()
                        .withBasedirOverride(tempDir)
                        .withUserSettings(false)
                        .withLocalRepositoryOverride(tempDir.resolve("local"))
                        .offline(offline)
                        .addRepositoriesOp(ContextOverrides.AddRepositoriesOp.REPLACE)
                        .repositories(List.of(
                                new RemoteRepository.Builder(
                                                "file",
                                                "default",
                                                tempDir.resolve("remote")
                                                        .toUri()
                                                        .toString())
                                        .build(),
                                new RemoteRepository.Builder(
                                                "http",
                                                "default",
                                                "http://" + server.getAddress().getHostString() + ":"
                                                        + server.getAddress().getPort() + "/")
                                        .build()))
                        .build());
    }

    private static List<String> offered(ToolboxCommandoImpl commando, String version, Duration cooldown)
            throws Exception {
        Artifact artifact = new DefaultArtifact("g:a:" + version);
        List<String> offered = new ArrayList<>();
        commando.versions(
                "test",
                () -> Stream.of(artifact),
                v -> true,
                (a, versions) -> {
                    versions.stream().map(Version::toString).forEach(offered::add);
                    return ArtifactVersionSelector.last().apply(a, versions);
                },
                cooldown);
        return offered;
    }

    @Test
    void youngVersionsAreNotOffered() throws Exception {
        try (Context context = context(false)) {
            ToolboxCommandoImpl commando = new ToolboxCommandoImpl(NopOutput.INSTANCE, context);
            assertEquals(List.of("1", "2", "3"), offered(commando, "1", null));
            assertEquals(0, artifactRequests.get());

            assertEquals(List.of("1", "2"), offered(commando, "1", COOLDOWN));
            int requests = artifactRequests.get();
            assertEquals(List.of("1", "2"), offered(commando, "1", COOLDOWN));
            assertEquals(requests, artifactRequests.get(), "publish dates should be cached");
        }
    }

    @Test
    void youngVersionsOutsideOfRangeAreNotOffered() throws Exception {
        try (Context context = context(false)) {
            ToolboxCommandoImpl commando = new ToolboxCommandoImpl(NopOutput.INSTANCE, context);
            assertEquals(List.of("1", "2"), offered(commando, "[1,2)", COOLDOWN));
            assertEquals(List.of("1", "2"), offered(commando, "[5,6)", COOLDOWN));
        }
    }

    @Test
    void cooldownFailsOffline() {
        try (Context context = context(true)) {
            ToolboxCommandoImpl commando = new ToolboxCommandoImpl(NopOutput.INSTANCE, context);
            assertThrows(IllegalStateException.class, () -> offered(commando, "1", COOLDOWN));
            assertEquals(0, artifactRequests.get());
        }
    }
}
