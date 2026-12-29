/*
 * Copyright (c) 2023-2026 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.toolbox.shared.internal;

import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.toMap;
import static org.apache.maven.search.api.request.BooleanQuery.and;
import static org.apache.maven.search.api.request.FieldQuery.fieldQuery;
import static org.apache.maven.search.api.request.Query.query;

import ca.vanzyl.provisio.archive.UnArchiver;
import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;
import com.github.packageurl.PackageURLBuilder;
import eu.maveniverse.domtrip.Document;
import eu.maveniverse.domtrip.maven.ExtensionsEditor;
import eu.maveniverse.domtrip.maven.PomEditor;
import eu.maveniverse.maven.mima.context.Context;
import eu.maveniverse.maven.mima.context.ContextOverrides;
import eu.maveniverse.maven.mima.context.HTTPProxy;
import eu.maveniverse.maven.mima.context.MavenSystemHome;
import eu.maveniverse.maven.mima.context.MavenUserHome;
import eu.maveniverse.maven.mima.context.Runtime;
import eu.maveniverse.maven.mima.context.internal.RuntimeSupport;
import eu.maveniverse.maven.mima.extensions.mhc4.MavenHttpClient4Factory;
import eu.maveniverse.maven.mima.extensions.mmr.MavenModelReader;
import eu.maveniverse.maven.mima.extensions.mmr.ModelResponse;
import eu.maveniverse.maven.toolbox.shared.ArtifactDifferentiator;
import eu.maveniverse.maven.toolbox.shared.ArtifactKeyFactory;
import eu.maveniverse.maven.toolbox.shared.ArtifactMapper;
import eu.maveniverse.maven.toolbox.shared.ArtifactMatcher;
import eu.maveniverse.maven.toolbox.shared.ArtifactNameMapper;
import eu.maveniverse.maven.toolbox.shared.ArtifactRecorder;
import eu.maveniverse.maven.toolbox.shared.ArtifactVersionMatcher;
import eu.maveniverse.maven.toolbox.shared.ArtifactVersionSelector;
import eu.maveniverse.maven.toolbox.shared.DependencyMatcher;
import eu.maveniverse.maven.toolbox.shared.FileUtils;
import eu.maveniverse.maven.toolbox.shared.ReactorLocator;
import eu.maveniverse.maven.toolbox.shared.ResolutionRoot;
import eu.maveniverse.maven.toolbox.shared.ResolutionScope;
import eu.maveniverse.maven.toolbox.shared.Result;
import eu.maveniverse.maven.toolbox.shared.Sink;
import eu.maveniverse.maven.toolbox.shared.Source;
import eu.maveniverse.maven.toolbox.shared.ToolboxCommando;
import eu.maveniverse.maven.toolbox.shared.ToolboxGraph;
import eu.maveniverse.maven.toolbox.shared.ToolboxResolver;
import eu.maveniverse.maven.toolbox.shared.ToolboxSearchApi;
import eu.maveniverse.maven.toolbox.shared.internal.domtrip.DOMTripUtils;
import eu.maveniverse.maven.toolbox.shared.output.Output;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.CharacterIterator;
import java.text.StringCharacterIterator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.apache.http.HttpEntity;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.maven.model.DependencyManagement;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.InputSource;
import org.apache.maven.model.Model;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.apache.maven.model.io.xpp3.MavenXpp3Writer;
import org.apache.maven.model.io.xpp3.MavenXpp3WriterEx;
import org.apache.maven.search.api.MAVEN;
import org.apache.maven.search.api.Record;
import org.apache.maven.search.api.SearchBackend;
import org.apache.maven.search.api.SearchRequest;
import org.apache.maven.search.api.SearchResponse;
import org.apache.maven.search.api.request.Query;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.collection.CollectResult;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.graph.DependencyFilter;
import org.eclipse.aether.graph.DependencyNode;
import org.eclipse.aether.graph.DependencyVisitor;
import org.eclipse.aether.metadata.Metadata;
import org.eclipse.aether.repository.ArtifactRepository;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.repository.RepositoryKeyFunction;
import org.eclipse.aether.resolution.ArtifactDescriptorException;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.resolution.DependencyResult;
import org.eclipse.aether.resolution.VersionRangeResolutionException;
import org.eclipse.aether.spi.connector.checksum.ChecksumAlgorithmFactorySelector;
import org.eclipse.aether.spi.connector.checksum.ChecksumAlgorithmHelper;
import org.eclipse.aether.spi.connector.layout.RepositoryLayout;
import org.eclipse.aether.spi.connector.layout.RepositoryLayoutProvider;
import org.eclipse.aether.spi.remoterepo.RepositoryKeyFunctionFactory;
import org.eclipse.aether.transfer.NoRepositoryLayoutException;
import org.eclipse.aether.util.artifact.ArtifactIdUtils;
import org.eclipse.aether.util.artifact.JavaScopes;
import org.eclipse.aether.util.artifact.SubArtifact;
import org.eclipse.aether.util.graph.visitor.CloningDependencyVisitor;
import org.eclipse.aether.util.graph.visitor.FilteringDependencyVisitor;
import org.eclipse.aether.util.graph.visitor.PathRecordingDependencyVisitor;
import org.eclipse.aether.util.graph.visitor.TreeDependencyVisitor;
import org.eclipse.aether.util.listener.ChainedRepositoryListener;
import org.eclipse.aether.util.version.GenericVersionScheme;
import org.eclipse.aether.version.InvalidVersionSpecificationException;
import org.eclipse.aether.version.Version;
import org.eclipse.aether.version.VersionConstraint;
import org.eclipse.aether.version.VersionScheme;

public class ToolboxCommandoImpl implements ToolboxCommando {
    protected final Output output;
    protected final Context context;
    protected final RepositorySystemSession session;
    protected final VersionScheme versionScheme;
    protected final ToolboxSearchApiImpl toolboxSearchApi;
    protected final ArtifactRecorderImpl artifactRecorder;
    protected final ToolboxResolverImpl toolboxResolver;
    protected final ToolboxGraph toolboxGraph; // nullable

    protected final Map<String, RemoteRepository> knownSearchRemoteRepositories;
    private final Map<String, Instant> publishDates = new ConcurrentHashMap<>();

    public ToolboxCommandoImpl(Output output, Context context) {
        this.output = requireNonNull(output, "output");
        this.context = requireNonNull(context, "context");
        this.versionScheme = new GenericVersionScheme();
        this.toolboxSearchApi = new ToolboxSearchApiImpl(output, context);
        this.artifactRecorder = new ArtifactRecorderImpl();
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession(context.repositorySystemSession());
        session.setRepositoryListener(
                ChainedRepositoryListener.newInstance(session.getRepositoryListener(), artifactRecorder));
        this.session = session;
        this.toolboxResolver = new ToolboxResolverImpl(
                output,
                context.repositorySystem(),
                session,
                new MavenModelReader(context),
                context.remoteRepositories(),
                versionScheme);

        // Graphviz is optional
        this.toolboxGraph = ToolboxGraph.create(output).orElse(null);
        this.knownSearchRemoteRepositories = Collections.unmodifiableMap(createKnownSearchRemoteRepositories());
    }

    @Override
    public Path basedir() {
        return context.basedir();
    }

    @Override
    public Output output() {
        return output;
    }

    @Override
    public RepositorySystem repositorySystem() {
        return context.repositorySystem();
    }

    @Override
    public RepositorySystemSession session() {
        return session;
    }

    @Override
    public List<RemoteRepository> remoteRepositories() {
        return context.remoteRepositories();
    }

    public ArtifactRecorder recorder() {
        return artifactRecorder;
    }

    protected Map<String, RemoteRepository> createKnownSearchRemoteRepositories() {
        Map<String, RemoteRepository> rr = new HashMap<>();
        rr.put(
                ContextOverrides.CENTRAL.getId(),
                parseRemoteRepository(
                        ContextOverrides.CENTRAL.getId() + "::central::" + ContextOverrides.CENTRAL.getUrl()));
        rr.put(
                "sonatype-oss-releases",
                parseRemoteRepository(
                        "sonatype-oss-releases::nx2::https://oss.sonatype.org/content/repositories/releases/"));
        rr.put(
                "sonatype-oss-staging",
                parseRemoteRepository("sonatype-oss-staging::nx2::https://oss.sonatype.org/content/groups/staging/"));
        rr.put(
                "sonatype-s01-releases",
                parseRemoteRepository(
                        "sonatype-s01-releases::nx2::https://s01.oss.sonatype.org/content/repositories/releases/"));
        rr.put(
                "sonatype-s01-staging",
                parseRemoteRepository(
                        "sonatype-s01-staging::nx2::https://s01.oss.sonatype.org/content/groups/staging/"));
        rr.put(
                "apache-releases",
                parseRemoteRepository(
                        "apache-releases::nx2::https://repository.apache.org/content/repositories/releases/"));
        rr.put(
                "apache-staging",
                parseRemoteRepository("apache-staging::nx2::https://repository.apache.org/content/groups/staging/"));
        rr.put(
                "apache-maven-staging",
                parseRemoteRepository(
                        "apache-maven-staging::nx2::https://repository.apache.org/content/groups/maven-staging-group/"));
        return rr;
    }

    @Override
    public ToolboxCommando withContextOverrides(ContextOverrides overrides) {
        return new ToolboxCommandoImpl(output, context.customize(overrides));
    }

    @Override
    public void close() {
        context.close();
    }

    @Override
    public Result<String> dump() {
        Runtime runtime = context.getRuntime();
        output.marker(Output.Verbosity.TIGHT)
                .emphasize("Toolbox {}")
                .normal(" (MIMA Runtime '{}' version {})")
                .say(getVersion(), runtime.name(), runtime.version());
        output.doTell("");
        output.tell("                  Maven {}", runtime.mavenVersion());
        output.tell("               Resolver {}", runtime.resolverVersion());
        output.tell("                Managed {}", runtime.managedRepositorySystem());
        output.tell("                Basedir {}", context.basedir());
        output.tell(
                "                Offline {}", context.repositorySystemSession().isOffline());

        MavenSystemHome mavenSystemHome = context.mavenSystemHome();
        output.tell("");
        output.tell("             MAVEN_HOME {}", mavenSystemHome == null ? "undefined" : mavenSystemHome.basedir());
        if (mavenSystemHome != null) {
            output.tell("           settings.xml {}", mavenSystemHome.settingsXml());
            output.tell("         toolchains.xml {}", mavenSystemHome.toolchainsXml());
        }

        MavenUserHome mavenUserHome = context.mavenUserHome();
        output.tell("");
        output.tell("              USER_HOME {}", mavenUserHome.basedir());
        output.tell("           settings.xml {}", mavenUserHome.settingsXml());
        output.tell("  settings-security.xml {}", mavenUserHome.settingsSecurityXml());
        output.tell("       local repository {}", mavenUserHome.localRepository());

        output.tell("");
        output.tell("               PROFILES");
        output.tell("                 Active {}", context.contextOverrides().getActiveProfileIds());
        output.tell("               Inactive {}", context.contextOverrides().getInactiveProfileIds());

        output.tell("");
        output.tell("    REMOTE REPOSITORIES");
        for (RemoteRepository repository : context.remoteRepositories()) {
            if (repository.getMirroredRepositories().isEmpty()) {
                output.tell("                        {}", repository);
            } else {
                output.tell("                        {}, mirror of", repository);
                for (RemoteRepository mirrored : repository.getMirroredRepositories()) {
                    output.tell("                          {}", mirrored);
                }
            }
        }

        if (context.httpProxy() != null) {
            HTTPProxy proxy = context.httpProxy();
            output.tell("");
            output.tell("             HTTP PROXY");
            output.tell("                    url {}://{}:{}", proxy.getProtocol(), proxy.getHost(), proxy.getPort());
            output.tell("          nonProxyHosts {}", proxy.getNonProxyHosts());
        }

        if (output.isHeard(Output.Verbosity.SUGGEST)) {
            output.suggest("");
            output.suggest("        USER PROPERTIES");
            context.repositorySystemSession().getUserProperties().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(e -> output.suggest("                         {}={}", e.getKey(), e.getValue()));
            output.suggest("      SYSTEM PROPERTIES");
            context.repositorySystemSession().getSystemProperties().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(e -> output.suggest("                         {}={}", e.getKey(), e.getValue()));
            output.suggest("      CONFIG PROPERTIES");
            context.repositorySystemSession().getConfigProperties().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(e -> output.suggest("                         {}={}", e.getKey(), e.getValue()));
            output.suggest("");

            if (output.isHeard(Output.Verbosity.CHATTER)) {
                output.tell("OUTPUT TEST:");
                output.chatter("Chatter: {}", "Message", new RuntimeException("runtime"));
                output.suggest("Suggest: {}", "Message", new RuntimeException("runtime"));
                output.tell("Tell: {}", "Message", new RuntimeException("runtime"));
                output.doTell("Do Tell: {}", "Message", new RuntimeException("runtime"));
            }
        }
        return Result.success("Success");
    }

    @Override
    public Result<Map<String, String>> dumpAsMap() {
        HashMap<String, String> result = new HashMap<>();
        result.put("toolbox.version", getVersion());

        Runtime runtime = context.getRuntime();
        result.put("mima.runtime.name", runtime.name());
        result.put("mima.runtime.version", runtime.version());

        result.put("maven.version", runtime.mavenVersion());
        result.put("maven.managed", String.valueOf(runtime.managedRepositorySystem()));
        if (context.mavenSystemHome() != null) {
            result.put("maven.home", String.valueOf(context.mavenSystemHome().basedir()));
            result.put(
                    "maven.settings", String.valueOf(context.mavenSystemHome().settingsXml()));
            result.put(
                    "maven.toolchains", String.valueOf(context.mavenSystemHome().toolchainsXml()));
        }
        result.put("user.home", String.valueOf(context.mavenUserHome().basedir()));
        result.put("user.settings", String.valueOf(context.mavenUserHome().settingsXml()));
        result.put("user.toolchains", String.valueOf(context.mavenUserHome().toolchainsXml()));
        result.put(
                "user.settingsSecurity", String.valueOf(context.mavenUserHome().settingsSecurityXml()));
        result.put("user.repository", String.valueOf(context.mavenUserHome().localRepository()));

        result.put(
                "profiles.active", String.join(",", context.contextOverrides().getActiveProfileIds()));
        result.put(
                "profiles.inactive", String.join(",", context.contextOverrides().getInactiveProfileIds()));

        result.put("basedir", String.valueOf(context.basedir()));

        result.put(
                "session.offline",
                String.valueOf(context.repositorySystemSession().isOffline()));

        int counter = 1;
        for (RemoteRepository repository : context.remoteRepositories()) {
            String repoPrefix = "repository." + counter++ + ".";
            result.put(repoPrefix + "id", repository.getId());
            result.put(repoPrefix + "url", repository.getUrl());
            result.put(repoPrefix + "contentType", repository.getContentType());
            result.put(
                    repoPrefix + "release",
                    String.valueOf(repository.getPolicy(false).isEnabled()));
            result.put(
                    repoPrefix + "snapshot",
                    String.valueOf(repository.getPolicy(true).isEnabled()));
            if (!repository.getMirroredRepositories().isEmpty()) {
                repoPrefix += "mirroring.";
                for (RemoteRepository mirrored : repository.getMirroredRepositories()) {
                    result.put(repoPrefix + "id", mirrored.getId());
                    result.put(repoPrefix + "url", mirrored.getUrl());
                }
            }
        }

        if (context.httpProxy() != null) {
            HTTPProxy proxy = context.httpProxy();
            result.put(
                    "session.httpProxy", "%s://%s:%s".formatted(proxy.getProtocol(), proxy.getHost(), proxy.getPort()));
            result.put("session.nonProxyHosts", proxy.getNonProxyHosts());
        }

        return Result.success(result);
    }

    @Override
    public ToolboxResolver getToolboxResolver() {
        return toolboxResolver;
    }

    @Override
    public ToolboxSearchApi getToolboxSearchApi() {
        return toolboxSearchApi;
    }

    @Override
    public ArtifactMapper parseArtifactMapperSpec(String spec) {
        return ArtifactMapper.build(context.repositorySystemSession().getConfigProperties(), spec);
    }

    @Override
    public ArtifactMatcher parseArtifactMatcherSpec(String spec) {
        return ArtifactMatcher.build(context.repositorySystemSession().getConfigProperties(), spec);
    }

    @Override
    public ArtifactNameMapper parseArtifactNameMapperSpec(String spec) {
        return ArtifactNameMapper.build(context.repositorySystemSession().getConfigProperties(), spec);
    }

    @Override
    public DependencyMatcher parseDependencyMatcherSpec(String spec) {
        return DependencyMatcher.build(context.repositorySystemSession().getConfigProperties(), spec);
    }

    @Override
    public ArtifactVersionMatcher parseArtifactVersionMatcherSpec(String spec) {
        return ArtifactVersionMatcher.build(
                versionScheme, context.repositorySystemSession().getConfigProperties(), spec);
    }

    @Override
    public ArtifactVersionSelector parseArtifactVersionSelectorSpec(String spec) {
        return ArtifactVersionSelector.build(
                versionScheme, context.repositorySystemSession().getConfigProperties(), spec);
    }

    @Override
    public ArtifactKeyFactory parseArtifactKeyFactorySpec(String spec) {
        return ArtifactKeyFactory.build(context.repositorySystemSession().getConfigProperties(), spec);
    }

    @Override
    public ArtifactDifferentiator parseArtifactDifferentiatorSpec(String spec) {
        return ArtifactDifferentiator.build(context.repositorySystemSession().getConfigProperties(), spec);
    }

    @Override
    public RemoteRepository parseRemoteRepository(String spec) {
        return toolboxResolver.parseRemoteRepository(spec);
    }

    @Override
    public Source<Artifact> artifactSource(String spec) {
        return ArtifactSources.build(context.repositorySystemSession().getConfigProperties(), this, spec);
    }

    @Override
    public Sink<Artifact> artifactSink(String spec, boolean dryRun) {
        return ArtifactSinks.build(context.repositorySystemSession().getConfigProperties(), this, dryRun, spec);
    }

    @Override
    public Sink<Dependency> dependencySink(String spec, boolean dryRun) {
        return DependencySinks.build(context.repositorySystemSession().getConfigProperties(), this, dryRun, spec);
    }

    @Override
    public ResolutionRoot loadGav(String gav, Collection<String> boms)
            throws InvalidVersionSpecificationException, VersionRangeResolutionException, ArtifactDescriptorException {
        return toolboxResolver.loadGav(gav, boms);
    }

    @Override
    public Artifact toArtifact(Dependency dependency) {
        try {
            // TODO: this is how Maven behaves, make it configurable?
            return toolboxResolver.mayResolveArtifactVersion(dependency.getArtifact(), ArtifactVersionSelector.last());
        } catch (InvalidVersionSpecificationException | VersionRangeResolutionException e) {
            output.warn("Could not resolve artifact version: {}", dependency.getArtifact(), e);
            return dependency.getArtifact();
        }
    }

    @Override
    public Optional<PackageURL> artifactPurl(RemoteRepository remoteRepository, Artifact artifact) {
        requireNonNull(remoteRepository, "remoteRepository is null");
        requireNonNull(artifact, "artifact is null");
        PackageURLBuilder builder = PackageURLBuilder.aPackageURL();
        builder.withType("maven");
        builder.withNamespace(artifact.getGroupId());
        builder.withName(artifact.getArtifactId());
        builder.withVersion(artifact.getVersion()); // artifact.getBaseVersion() ?
        boolean central = "central".equals(remoteRepository.getId());
        if (!central) {
            builder.withQualifier("repository_url", remoteRepository.getUrl());
        }
        try {
            return Optional.of(builder.build());
        } catch (MalformedPackageURLException e) {
            output.warn("Malformed PURL", e);
            return Optional.empty();
        }
    }

    @Override
    public Optional<URI> artifactUri(RemoteRepository remoteRepository, Artifact artifact) {
        requireNonNull(remoteRepository, "remoteRepository is null");
        requireNonNull(artifact, "artifact is null");
        AtomicReference<URI> result = new AtomicReference<>(null);
        remoteRepositoryUri(remoteRepository)
                .ifPresent(baseUri -> remoteRepositoryLayout(remoteRepository).ifPresent(layout -> {
                    result.set(baseUri.resolve(layout.getLocation(artifact, false)));
                }));
        return Optional.ofNullable(result.get());
    }

    @Override
    public Optional<RemoteRepository> remoteRepository(String repositoryId) {
        requireNonNull(repositoryId, "repositoryId is null");
        return context.remoteRepositories().stream()
                .filter(r -> repositoryId.equals(r.getId()))
                .findFirst();
    }

    @Override
    public Optional<RepositoryLayout> remoteRepositoryLayout(RemoteRepository remoteRepository) {
        requireNonNull(remoteRepository, "repositoryId is null");
        try {
            return Optional.of(context.lookup()
                    .lookup(RepositoryLayoutProvider.class)
                    .orElseThrow()
                    .newRepositoryLayout(session, remoteRepository));
        } catch (NoRepositoryLayoutException e) {
            output.warn("Could not get repository layout", e);
        }
        return Optional.empty();
    }

    @Override
    public Optional<URI> remoteRepositoryUri(RemoteRepository remoteRepository) {
        requireNonNull(remoteRepository, "remoteRepository is null");
        if (!"http".equalsIgnoreCase(remoteRepository.getProtocol())
                && !"https".equalsIgnoreCase(remoteRepository.getProtocol())) {
            output.warn("Invalid remote repository protocol: {}", remoteRepository.getProtocol());
            return Optional.empty();
        }
        try {
            URI uri = new URI(remoteRepository.getUrl()).parseServerAuthority();
            if (uri.isOpaque()) {
                throw new URISyntaxException(remoteRepository.getUrl(), "URL must not be opaque");
            }
            if (uri.getRawFragment() != null || uri.getRawQuery() != null) {
                throw new URISyntaxException(remoteRepository.getUrl(), "URL must not have fragment or query");
            }
            String path = uri.getPath();
            if (path == null) {
                path = "/";
            }
            if (!path.startsWith("/")) {
                path = "/" + path;
            }
            if (!path.endsWith("/")) {
                path = path + "/";
            }
            return Optional.of(URI.create(uri.getScheme() + "://" + uri.getRawAuthority() + path));
        } catch (URISyntaxException e) {
            output.warn("Could not get remote repository URL", e);
            return Optional.empty();
        }
    }

    /**
     * Helper method to build classpath string out of {@link DependencyResult}.
     */
    protected String classpath(DependencyResult dependencyResult) {
        StringBuilder buffer = new StringBuilder(1024);
        for (ArtifactResult artifactResult : dependencyResult.getArtifactResults()) {
            Artifact artifact = artifactResult.getArtifact();
            if (artifact.getPath() != null) {
                if (!buffer.isEmpty()) {
                    buffer.append(File.pathSeparatorChar);
                }
                buffer.append(artifact.getPath().toAbsolutePath());
            }
        }
        return buffer.toString();
    }

    /**
     * Helper method to return resolved artifacts out of {@link DependencyResult}.
     */
    protected List<Artifact> resolvedArtifacts(DependencyResult dependencyResult) {
        return dependencyResult.getArtifactResults().stream()
                .filter(ArtifactResult::isResolved)
                .map(r -> origin(r.getArtifact(), r.getRepository()))
                .toList();
    }

    @Override
    public Result<String> classpath(ResolutionScope resolutionScope, Collection<ResolutionRoot> resolutionRoots)
            throws Exception {
        DependencyResult dependencyResult;
        if (resolutionRoots.size() == 1) {
            ResolutionRoot resolutionRoot = resolutionRoots.iterator().next();
            output.suggest("Resolving {}", resolutionRoot.getArtifact());
            dependencyResult = toolboxResolver.resolve(resolutionScope, toolboxResolver.loadRoot(resolutionRoot));
        } else if (resolutionRoots.size() > 1) {
            List<Dependency> dependencies = new ArrayList<>(resolutionRoots.size());
            for (ResolutionRoot resolutionRoot : resolutionRoots) {
                if (!resolutionRoot.isLoad()) {
                    throw new IllegalArgumentException("Cannot resolve non-load dependency: " + resolutionRoot);
                }
                output.suggest("Resolving as dependency {}", resolutionRoot.getArtifact());
                dependencies.add(new Dependency(resolutionRoot.getArtifact(), JavaScopes.COMPILE));
            }
            dependencyResult = toolboxResolver.resolve(
                    resolutionScope,
                    ResolutionRoot.ofNotLoaded(new DefaultArtifact("fake:fake:1.0"))
                            .withDependencies(dependencies)
                            .build());
        } else {
            return Result.success("");
        }
        String classpathString = classpath(dependencyResult);
        output.doTell(classpathString);
        return Result.success(classpathString);
    }

    @Override
    public Result<List<Artifact>> classpathList(
            ResolutionScope resolutionScope, Collection<ResolutionRoot> resolutionRoots, boolean details)
            throws Exception {
        DependencyResult dependencyResult;
        if (resolutionRoots.size() == 1) {
            ResolutionRoot resolutionRoot = resolutionRoots.iterator().next();
            output.suggest("Resolving {}", resolutionRoot.getArtifact());
            dependencyResult = toolboxResolver.resolve(resolutionScope, toolboxResolver.loadRoot(resolutionRoot));
        } else if (resolutionRoots.size() > 1) {
            List<Dependency> dependencies = new ArrayList<>(resolutionRoots.size());
            for (ResolutionRoot resolutionRoot : resolutionRoots) {
                if (!resolutionRoot.isLoad()) {
                    throw new IllegalArgumentException("Cannot resolve non-load dependency: " + resolutionRoot);
                }
                output.suggest("Resolving as dependency {}", resolutionRoot.getArtifact());
                dependencies.add(new Dependency(resolutionRoot.getArtifact(), JavaScopes.COMPILE));
            }
            dependencyResult = toolboxResolver.resolve(
                    resolutionScope,
                    ResolutionRoot.ofNotLoaded(new DefaultArtifact("fake:fake:1.0"))
                            .withDependencies(dependencies)
                            .build());
        } else {
            return Result.success(List.of());
        }
        List<Artifact> result = resolvedArtifacts(dependencyResult);
        try (ArtifactSinks.StatArtifactSink sink = ArtifactSinks.statArtifactSink(0, true, details, output, this)) {
            sink.accept(result);
        }
        return Result.success(result);
    }

    @Override
    public Result<Map<String, String>> classpathDiff(
            ResolutionScope resolutionScope,
            ResolutionRoot resolutionRoot1,
            ResolutionRoot resolutionRoot2,
            boolean unified)
            throws Exception {
        output.suggest("Resolving {}", resolutionRoot1.getArtifact());
        DependencyResult dependencyResult1 =
                toolboxResolver.resolve(resolutionScope, toolboxResolver.loadRoot(resolutionRoot1));
        output.suggest("Resolving {}", resolutionRoot2.getArtifact());
        DependencyResult dependencyResult2 =
                toolboxResolver.resolve(resolutionScope, toolboxResolver.loadRoot(resolutionRoot2));

        new ArtifactListComparator(output, unified)
                .compare(
                        resolutionRoot1.getArtifact(),
                        resolvedArtifacts(dependencyResult1),
                        resolutionRoot2.getArtifact(),
                        resolvedArtifacts(dependencyResult2));
        return Result.success(Map.of(classpath(dependencyResult1), classpath(dependencyResult2)));
    }

    @Override
    public Result<Map<String, String>> classpathConflict(
            ResolutionScope resolutionScope,
            ResolutionRoot resolutionRoot1,
            ResolutionRoot resolutionRoot2,
            ArtifactKeyFactory artifactKeyFactory,
            Map<String, Function<Artifact, String>> differentiators)
            throws Exception {
        output.suggest("Resolving {}", resolutionRoot1.getArtifact());
        DependencyResult dependencyResult1 =
                toolboxResolver.resolve(resolutionScope, toolboxResolver.loadRoot(resolutionRoot1));
        output.suggest("Resolving {}", resolutionRoot2.getArtifact());
        DependencyResult dependencyResult2 =
                toolboxResolver.resolve(resolutionScope, toolboxResolver.loadRoot(resolutionRoot2));

        new ArtifactConflictComparator(output, artifactKeyFactory, differentiators)
                .compare(
                        resolutionRoot1.getArtifact(),
                        resolvedArtifacts(dependencyResult1),
                        resolutionRoot2.getArtifact(),
                        resolvedArtifacts(dependencyResult2));
        return Result.success(Map.of(classpath(dependencyResult1), classpath(dependencyResult2)));
    }

    @Override
    public Result<List<Artifact>> copy(Source<Artifact> source, Sink<Artifact> sink) throws Exception {
        try (source;
                sink) {
            ArtifactSinks.CollectingArtifactSink collectingArtifactSink = ArtifactSinks.collectingArtifactSink();
            ArtifactSinks.teeArtifactSink(sink, collectingArtifactSink)
                    .accept(source.get()
                            .map(a -> {
                                try {
                                    if (a.getPath() == null) {
                                        ArtifactResult ar = toolboxResolver.resolveArtifact(a);
                                        if (ar.isResolved()) {
                                            return origin(ar.getArtifact(), ar.getRepository());
                                        } else {
                                            return null;
                                        }
                                    } else {
                                        return a;
                                    }
                                } catch (ArtifactResolutionException e) {
                                    // TODO: maybe be more permissive? Or allow caller to specify strategy?
                                    throw new RuntimeException(e);
                                }
                            })
                            .filter(Objects::nonNull));
            output.tell("Copied {} artifacts", collectingArtifactSink.collect().size());
            return Result.success(collectingArtifactSink.collect());
        }
    }

    @Override
    public Result<List<Artifact>> copyTransitive(
            ResolutionScope resolutionScope, Collection<ResolutionRoot> resolutionRoots, Sink<Artifact> sink)
            throws Exception {
        ArrayList<Artifact> artifactResults = new ArrayList<>();
        for (ResolutionRoot resolutionRoot : resolutionRoots) {
            output.suggest("Resolving {}", resolutionRoot.getArtifact());
            resolutionRoot = toolboxResolver.loadRoot(resolutionRoot);
            DependencyResult dependencyResult =
                    toolboxResolver.resolve(resolutionScope, toolboxResolver.loadRoot(resolutionRoot));
            artifactResults.addAll(dependencyResult.getArtifactResults().stream()
                    .filter(ArtifactResult::isResolved)
                    .map(r -> origin(r.getArtifact(), r.getRepository()))
                    .toList());
        }
        return copy(artifactResults::stream, sink);
    }

    @Override
    public Result<List<Artifact>> copyRecorded(boolean stopRecording, Sink<Artifact> sink) throws Exception {
        artifactRecorder.setActive(!stopRecording);
        return copy(artifactRecorder, sink);
    }

    @Override
    public Result<Map<String, List<RemoteRepository>>> listRepositories(
            ResolutionScope resolutionScope, Map<String, ResolutionRoot> resolutionRoots) throws Exception {
        HashMap<String, List<RemoteRepository>> result = new HashMap<>();
        RepositoryKeyFunction repositoryKeyFunction = context.lookup()
                .lookup(RepositoryKeyFunctionFactory.class)
                .orElseThrow(() -> new IllegalStateException("RepositoryKeyFunctionFactory not available"))
                .systemRepositoryKeyFunction(session);
        for (Map.Entry<String, ResolutionRoot> entry : resolutionRoots.entrySet()) {
            String contextName = entry.getKey();
            ResolutionRoot resolutionRoot = entry.getValue();
            output.chatter("Loading root of {} {}", contextName, resolutionRoot.getArtifact());
            ResolutionRoot root = toolboxResolver.loadRoot(resolutionRoot);
            output.chatter("Collecting graph of: {}", resolutionRoot.getArtifact());
            CollectResult collectResult = toolboxResolver.collect(
                    resolutionScope, root.getArtifact(), root.getDependencies(), root.getManagedDependencies(), false);
            // keyed by repository key, as intent/auth/proxy differ between session repos and aggregated node repos
            SeenRepositories repositories = new SeenRepositories(repositoryKeyFunction);
            Dependency sentinel = new Dependency(new DefaultArtifact("sentinel:sentinel:sentinel"), "");
            remoteRepositories().forEach(r -> repositories.add(r, sentinel));
            ArrayDeque<Dependency> path = new ArrayDeque<>();
            collectResult.getRoot().accept(new TreeDependencyVisitor(new DependencyVisitor() {
                @Override
                public boolean visitEnter(DependencyNode node) {
                    Dependency parent = path.peek() == null ? sentinel : path.peek();
                    node.getRepositories().forEach(r -> repositories.add(r, parent));
                    path.push(node.getDependency() != null ? node.getDependency() : sentinel);
                    return true;
                }

                @Override
                public boolean visitLeave(DependencyNode node) {
                    path.pop();
                    return true;
                }
            }));
            if (repositories.originals.isEmpty()) {
                output.tell("No remote repository is used by {} {}.", contextName, resolutionRoot.getArtifact());
                result.put(contextName, List.of());
                continue;
            }

            output.tell("Remote repositories used by {} {}.", contextName, resolutionRoot.getArtifact());
            repositories.originals.forEach((key, r) -> {
                if (r.getMirroredRepositories().isEmpty()) {
                    output.tell(" * {}", r);
                    Dependency firstIntroduced = repositories.introducedBy.get(key);
                    output.tell("   First introduced on {}", firstIntroduced == sentinel ? "root" : firstIntroduced);
                }
            });
            repositories.mirrored.forEach((key, r) -> {
                output.tell(" * {}", r);
                Dependency firstIntroduced = repositories.mirroredIntroducedBy.get(key);
                output.tell("   First introduced on {}", firstIntroduced == sentinel ? "root" : firstIntroduced);
                output.tell("   Mirrored by {}", repositories.mirrors.get(key));
            });
            result.put(contextName, List.copyOf(repositories.originals.values()));
        }
        return Result.success(result);
    }

    /**
     * Repositories deduplicated by repository key, first seen instance wins. Mirrored repositories are tracked from every
     * instance, as resolver keeps the key but merges in new mirrored repositories while collecting.
     */
    static final class SeenRepositories {
        private final RepositoryKeyFunction keyFunction;
        final LinkedHashMap<String, RemoteRepository> originals = new LinkedHashMap<>();
        final HashMap<String, Dependency> introducedBy = new HashMap<>();
        final LinkedHashMap<String, RemoteRepository> mirrored = new LinkedHashMap<>();
        final HashMap<String, Dependency> mirroredIntroducedBy = new HashMap<>();
        final HashMap<String, RemoteRepository> mirrors = new HashMap<>();

        SeenRepositories(RepositoryKeyFunction keyFunction) {
            this.keyFunction = keyFunction;
        }

        void add(RemoteRepository repository, Dependency introducer) {
            String key = keyFunction.apply(repository, null);
            originals.putIfAbsent(key, repository);
            introducedBy.putIfAbsent(key, introducer);
            for (RemoteRepository member : repository.getMirroredRepositories()) {
                String memberKey = keyFunction.apply(member, null);
                mirrored.putIfAbsent(memberKey, member);
                mirroredIntroducedBy.putIfAbsent(memberKey, introducer);
                mirrors.putIfAbsent(memberKey, repository);
            }
        }
    }

    @Override
    public Result<Map<Artifact, List<Version>>> listAvailablePlugins(
            Collection<String> groupIds,
            BiFunction<Artifact, List<Version>, String> selector,
            Predicate<Version> matcher)
            throws Exception {
        output.suggest("Listing plugins in groupIds: {}", groupIds);
        Map<Artifact, List<Version>> plugins = toolboxResolver.listAvailablePlugins(groupIds, selector, matcher);
        for (Map.Entry<Artifact, List<Version>> entry : plugins.entrySet()) {
            output.tell(entry.getKey().toString());
            output.chatter(" * Available versions: {}", entry.getValue());
        }
        return plugins.isEmpty() ? Result.failure("No plugins") : Result.success(plugins);
    }

    @Override
    public Result<String> recordStart() {
        boolean result = artifactRecorder.setActive(true);
        if (result) {
            artifactRecorder.clear();
            output.tell("Started recorder...");
        } else {
            output.tell("Recorder was already started.");
        }
        return result ? Result.success("Started") : Result.failure("No recorder state changed");
    }

    @Override
    public Result<RecordStats> recordStats() {
        boolean active = artifactRecorder.isActive();
        int recordedCount = artifactRecorder.recordedCount();
        output.tell("Recorder is {}; recorded {} artifacts so far", active ? "started" : "stopped", recordedCount);
        return Result.success(new RecordStats(active, recordedCount));
    }

    @Override
    public Result<String> recordStop() {
        boolean result = artifactRecorder.setActive(false);
        if (result) {
            output.tell("Stopped recorder, recorded {} artifacts", artifactRecorder.recordedCount());
        } else {
            output.tell("Recorder was not started.");
        }
        return result ? Result.success("Stopped") : Result.failure("No recorder state changed");
    }

    @Override
    public Result<Path> localRepository() throws Exception {
        Result<Path> result = Result.success(session.getLocalRepository().getBasePath());
        result.getData().ifPresent(path -> output.tell(path.toString()));
        return result;
    }

    @Override
    public Result<Path> artifactPath(Artifact artifact, RemoteRepository repository) throws Exception {
        Result<Path> result;
        if (repository == null) {
            result = Result.success(session.getLocalRepository()
                    .getBasePath()
                    .relativize(session.getLocalRepositoryManager().getAbsolutePathForLocalArtifact(artifact)));
        } else {
            result = Result.success(session.getLocalRepository()
                    .getBasePath()
                    .relativize(session.getLocalRepositoryManager()
                            .getAbsolutePathForRemoteArtifact(artifact, repository, "toolbox")));
        }
        result.getData().ifPresent(path -> output.tell(path.toString()));
        return result;
    }

    @Override
    public Result<Path> metadataPath(Metadata metadata, RemoteRepository repository) throws Exception {
        Result<Path> result;
        if (repository == null) {
            result = Result.success(session.getLocalRepository()
                    .getBasePath()
                    .relativize(session.getLocalRepositoryManager().getAbsolutePathForLocalMetadata(metadata)));
        } else {
            result = Result.success(session.getLocalRepository()
                    .getBasePath()
                    .relativize(session.getLocalRepositoryManager()
                            .getAbsolutePathForRemoteMetadata(metadata, repository, "toolbox")));
        }
        result.getData().ifPresent(path -> output.tell(path.toString()));
        return result;
    }

    @Override
    public Result<List<Artifact>> resolve(
            Source<Artifact> artifactSource,
            boolean poms,
            boolean sources,
            boolean javadoc,
            boolean signature,
            Sink<Artifact> sink)
            throws Exception {
        List<Artifact> result = new ArrayList<>();
        List<Artifact> artifacts = artifactSource.get().collect(Collectors.toList());
        output.marker(Output.Verbosity.NORMAL)
                .emphasize("Resolving ")
                .outstanding(artifacts.toString())
                .say();
        try (Sink<Artifact> artifactSink =
                ArtifactSinks.teeArtifactSink(sink, ArtifactSinks.statArtifactSink(0, true, true, output, this))) {
            List<Artifact> artifactResults = toolboxResolver.resolveArtifacts(artifacts).stream()
                    .map(r -> origin(r.getArtifact(), r.getRepository()))
                    .collect(Collectors.toList());
            result.addAll(artifactResults);
            artifactSink.accept(artifactResults);
            if (poms || sources || javadoc || signature) {
                HashSet<Artifact> subartifacts = new HashSet<>();
                artifacts.forEach(a -> {
                    if (poms && a.getClassifier().isEmpty()) {
                        subartifacts.add(new SubArtifact(a, "", "pom"));
                    }
                    if (sources && a.getClassifier().isEmpty()) {
                        subartifacts.add(new SubArtifact(a, "sources", "jar"));
                    }
                    if (javadoc && a.getClassifier().isEmpty()) {
                        subartifacts.add(new SubArtifact(a, "javadoc", "jar"));
                    }
                    if (signature && !a.getExtension().endsWith(".asc")) {
                        subartifacts.add(new SubArtifact(a, "*", "*.asc"));
                    }
                });
                if (!subartifacts.isEmpty()) {
                    output.suggest("Resolving (best effort) {}", subartifacts);
                    try {
                        List<Artifact> subartifactResults = toolboxResolver.resolveArtifacts(subartifacts).stream()
                                .map(r -> origin(r.getArtifact(), r.getRepository()))
                                .collect(Collectors.toList());
                        result.addAll(subartifactResults);
                        artifactSink.accept(subartifactResults);
                    } catch (ArtifactResolutionException e) {
                        // ignore, this is "best effort"
                        List<Artifact> bestEffort = e.getResults().stream()
                                .filter(ArtifactResult::isResolved)
                                .map(r -> origin(r.getArtifact(), r.getRepository()))
                                .collect(Collectors.toList());
                        result.addAll(bestEffort);
                        artifactSink.accept(bestEffort);
                    }
                }
            }
            return result.isEmpty() ? Result.failure("No artifacts") : Result.success(result);
        }
    }

    @Override
    public Result<List<Artifact>> resolveTransitive(
            ResolutionScope resolutionScope,
            Collection<ResolutionRoot> resolutionRoots,
            boolean poms,
            boolean sources,
            boolean javadoc,
            boolean signature,
            Sink<Artifact> sink)
            throws Exception {
        ArtifactSinks.StatArtifactSink stat = ArtifactSinks.statArtifactSink(0, false, false, output, this);
        try (Sink<Artifact> artifactSink = ArtifactSinks.teeArtifactSink(sink, stat)) {
            for (ResolutionRoot resolutionRoot : resolutionRoots) {
                doResolveTransitive(
                        resolutionScope,
                        resolutionRoot,
                        poms,
                        sources,
                        javadoc,
                        signature,
                        ArtifactSinks.teeArtifactSink(
                                ArtifactSinks.nonClosingArtifactSink(artifactSink),
                                ArtifactSinks.statArtifactSink(1, true, true, output, this)));
            }
        }
        return stat.getSeenArtifacts().isEmpty()
                ? Result.failure("No artifacts")
                : Result.success(stat.getSeenArtifacts());
    }

    protected void doResolveTransitive(
            ResolutionScope resolutionScope,
            ResolutionRoot resolutionRoot,
            boolean poms,
            boolean sources,
            boolean javadoc,
            boolean signature,
            Sink<Artifact> sink)
            throws Exception {
        try (Sink<Artifact> artifactSink = sink) {
            output.marker(Output.Verbosity.NORMAL)
                    .emphasize("Resolving ")
                    .outstanding(ArtifactIdUtils.toId(resolutionRoot.getArtifact()))
                    .say();
            DependencyResult dependencyResult =
                    toolboxResolver.resolve(resolutionScope, toolboxResolver.loadRoot(resolutionRoot));
            artifactSink.accept(dependencyResult.getArtifactResults().stream()
                    .map(r -> origin(r.getArtifact(), r.getRepository()))
                    .collect(Collectors.toList()));

            if (poms || sources || javadoc || signature) {
                HashSet<Artifact> subartifacts = new HashSet<>();
                dependencyResult.getArtifactResults().stream()
                        .map(r -> origin(r.getArtifact(), r.getRepository()))
                        .forEach(a -> {
                            if (poms && a.getClassifier().isEmpty()) {
                                subartifacts.add(new SubArtifact(a, "", "pom"));
                            }
                            if (sources && a.getClassifier().isEmpty()) {
                                subartifacts.add(new SubArtifact(a, "sources", "jar"));
                            }
                            if (javadoc && a.getClassifier().isEmpty()) {
                                subartifacts.add(new SubArtifact(a, "javadoc", "jar"));
                            }
                            if (signature && !a.getExtension().endsWith(".asc")) {
                                subartifacts.add(new SubArtifact(a, "*", "*.asc"));
                            }
                        });
                if (!subartifacts.isEmpty()) {
                    output.suggest("Resolving (best effort) {}", subartifacts);
                    try {
                        List<ArtifactResult> subartifactResults = toolboxResolver.resolveArtifacts(subartifacts);
                        artifactSink.accept(subartifactResults.stream()
                                .map(r -> origin(r.getArtifact(), r.getRepository()))
                                .collect(Collectors.toList()));
                    } catch (ArtifactResolutionException e) {
                        // ignore, this is "best effort"
                        artifactSink.accept(e.getResults().stream()
                                .filter(ArtifactResult::isResolved)
                                .map(r -> origin(r.getArtifact(), r.getRepository()))
                                .collect(Collectors.toList()));
                    }
                }
            }
        }
    }

    @Override
    public Result<CollectResult> tree(
            ResolutionScope resolutionScope,
            ResolutionRoot resolutionRoot,
            boolean verboseTree,
            boolean verboseTreeNode,
            DependencyMatcher dependencyMatcher)
            throws Exception {
        CollectResult collectResult = doTree(resolutionScope, resolutionRoot, verboseTree, dependencyMatcher);
        collectResult
                .getRoot()
                .accept(new DependencyGraphDumper(
                        output::tell,
                        verboseTreeNode
                                ? DependencyGraphDumper.defaultsWith(DependencyGraphDumper.allArtifactProperties())
                                : DependencyGraphDumper.defaultsWith(),
                        output.tool(
                                DependencyGraphDecorators.TreeDecorator.class,
                                DependencyGraphDecorators.defaultSupplier())));
        return Result.success(collectResult);
    }

    @Override
    public Result<Map<CollectResult, CollectResult>> treeDiff(
            ResolutionScope resolutionScope,
            ResolutionRoot resolutionRoot1,
            ResolutionRoot resolutionRoot2,
            boolean verboseTree,
            DependencyMatcher dependencyMatcher)
            throws Exception {
        CollectResult collectResult1 = doTree(resolutionScope, resolutionRoot1, verboseTree, dependencyMatcher);
        CollectResult collectResult2 = doTree(resolutionScope, resolutionRoot2, verboseTree, dependencyMatcher);
        new DependencyGraphComparator(
                        output::tell,
                        DependencyGraphDumper.defaultsWith(),
                        output.tool(
                                DependencyGraphDecorators.TreeDecorator.class,
                                DependencyGraphDecorators.defaultSupplier()))
                .compare(collectResult1.getRoot(), collectResult2.getRoot());
        return Result.success(Map.of(collectResult1, collectResult2));
    }

    protected CollectResult doTree(
            ResolutionScope resolutionScope,
            ResolutionRoot resolutionRoot,
            boolean verboseTree,
            DependencyMatcher dependencyMatcher)
            throws Exception {
        output.suggest("Loading root of: {}", resolutionRoot.getArtifact());
        ResolutionRoot root = toolboxResolver.loadRoot(resolutionRoot);
        output.suggest("Collecting graph of: {}", resolutionRoot.getArtifact());
        CollectResult collectResult = toolboxResolver.collect(
                resolutionScope,
                root.getArtifact(),
                root.getDependencies(),
                root.getManagedDependencies(),
                verboseTree);
        CloningDependencyVisitor cloningDependencyVisitor = new CloningDependencyVisitor();
        collectResult.getRoot().accept(new FilteringDependencyVisitor(cloningDependencyVisitor, new DependencyFilter() {
            @Override
            public boolean accept(DependencyNode node, List<DependencyNode> parents) {
                return node.getDependency() == null || dependencyMatcher.test(node.getDependency());
            }
        }));

        DependencyNode clone = cloningDependencyVisitor.getRootNode();
        collectResult.setRoot(clone);
        return collectResult;
    }

    @Override
    public Result<CollectResult> dirtyTree(
            ResolutionScope resolutionScope,
            ResolutionRoot resolutionRoot,
            int dirtyLevelPast,
            boolean conflictResolve,
            DependencyMatcher dependencyMatcher)
            throws Exception {
        output.suggest("Loading root of: {}", resolutionRoot.getArtifact());
        ResolutionRoot root = toolboxResolver.loadRoot(resolutionRoot);
        output.suggest("Collecting graph of: {}", resolutionRoot.getArtifact());
        CollectResult collectResult = toolboxResolver.collectDirty(
                resolutionScope,
                root.getArtifact(),
                root.getDependencies(),
                root.getManagedDependencies(),
                dirtyLevelPast,
                conflictResolve);
        CloningDependencyVisitor cloningDependencyVisitor = new CloningDependencyVisitor();
        collectResult.getRoot().accept(new FilteringDependencyVisitor(cloningDependencyVisitor, new DependencyFilter() {
            @Override
            public boolean accept(DependencyNode node, List<DependencyNode> parents) {
                return node.getDependency() == null || dependencyMatcher.test(node.getDependency());
            }
        }));

        DependencyNode clone = cloningDependencyVisitor.getRootNode();
        clone.accept(new TreeDependencyVisitor(new DependencyGraphDumper(
                output::tell,
                DependencyGraphDumper.defaultsWith(),
                output.tool(
                        DependencyGraphDecorators.TreeDecorator.class, DependencyGraphDecorators.defaultSupplier()))));
        collectResult.setRoot(clone);
        return Result.success(collectResult);
    }

    @Override
    public Result<List<List<Artifact>>> treeFind(
            ResolutionScope resolutionScope,
            ResolutionRoot resolutionRoot,
            boolean verboseTree,
            ArtifactMatcher artifactMatcher,
            boolean showManagement)
            throws Exception {
        output.suggest("Loading root of: {}", resolutionRoot.getArtifact());
        ResolutionRoot root = toolboxResolver.loadRoot(resolutionRoot);
        output.suggest("Collecting graph of: {}", resolutionRoot.getArtifact());
        CollectResult collectResult = toolboxResolver.collect(
                resolutionScope,
                root.getArtifact(),
                root.getDependencies(),
                root.getManagedDependencies(),
                verboseTree);
        PathRecordingDependencyVisitor pathRecordingDependencyVisitor = new PathRecordingDependencyVisitor(
                (node, parents) -> node.getArtifact() != null && artifactMatcher.test(node.getArtifact()));
        collectResult.getRoot().accept(pathRecordingDependencyVisitor);
        List<List<Artifact>> result = new ArrayList<>();
        if (!pathRecordingDependencyVisitor.getPaths().isEmpty()) {
            Dependency management = null;
            for (List<DependencyNode> path : pathRecordingDependencyVisitor.getPaths()) {
                result.add(path.stream().map(DependencyNode::getArtifact).collect(Collectors.toList()));
                String indent = "";
                for (DependencyNode node : path) {
                    output.tell(
                            "{}-> {}",
                            indent,
                            node.getDependency() != null ? node.getDependency() : node.getArtifact());
                    if (showManagement) {
                        Dependency newManagement = null;
                        if (Objects.equals(node.getArtifact(), resolutionRoot.getArtifact())) {
                            newManagement = resolutionRoot.getManagedDependencies().stream()
                                    .filter(d -> d.getArtifact() != null && artifactMatcher.test(d.getArtifact()))
                                    .findFirst()
                                    .orElse(null);
                        } else if (node.getArtifact() != null) {
                            newManagement = toolboxResolver
                                    .loadRoot(ResolutionRoot.ofLoaded(node.getArtifact())
                                            .build())
                                    .getManagedDependencies()
                                    .stream()
                                    .filter(d -> d.getArtifact() != null && artifactMatcher.test(d.getArtifact()))
                                    .findFirst()
                                    .orElse(null);
                            ;
                        }
                        if (management != null || newManagement != null) {
                            if (management == null) {
                                management = newManagement;
                            }
                            output.tell("{}   eff mgmt {}", indent, management);
                            if (newManagement != null && management != newManagement) {
                                output.tell(
                                        "{}   new mgmt {}",
                                        indent,
                                        output.marker(Output.Verbosity.NORMAL).scary("IGNORED: " + newManagement));
                            }
                        } else {
                            output.tell("{}   eff mgmt n/a", indent);
                        }
                    }
                    indent += "  ";
                }
            }
        }
        return Result.success(result);
    }

    @Override
    public Result<List<Dependency>> dmList(ResolutionRoot resolutionRoot, boolean verboseList) throws Exception {
        AtomicInteger counter = new AtomicInteger(0);
        List<Dependency> result = toolboxResolver.loadRoot(resolutionRoot).getManagedDependencies();
        result.forEach(d -> output.tell(
                " {}. {}", counter.incrementAndGet(), d.getScope().trim().isEmpty() ? d.getArtifact() : d));
        return Result.success(result);
    }

    @Override
    public Result<Map<List<Dependency>, List<Dependency>>> dmListConflict(
            ResolutionRoot resolutionRoot1,
            ResolutionRoot resolutionRoot2,
            ArtifactKeyFactory artifactKeyFactory,
            Map<String, Function<Artifact, String>> differentiators)
            throws Exception {
        output.suggest("Resolving {}", resolutionRoot1.getArtifact());
        List<Dependency> dependencyResult1 =
                toolboxResolver.loadRoot(resolutionRoot1).getManagedDependencies();
        output.suggest("Resolving {}", resolutionRoot2.getArtifact());
        List<Dependency> dependencyResult2 =
                toolboxResolver.loadRoot(resolutionRoot2).getManagedDependencies();

        new ArtifactConflictComparator(output, artifactKeyFactory, differentiators)
                .compare(
                        resolutionRoot1.getArtifact(),
                        dependencyResult1.stream()
                                .map(Dependency::getArtifact)
                                .filter(Objects::nonNull)
                                .toList(),
                        resolutionRoot2.getArtifact(),
                        dependencyResult2.stream()
                                .map(Dependency::getArtifact)
                                .filter(Objects::nonNull)
                                .toList());
        return Result.success(Map.of(dependencyResult1, dependencyResult2));
    }

    @Override
    public Result<CollectResult> dmTree(ResolutionRoot resolutionRoot, boolean verboseTree) throws Exception {
        resolutionRoot = toolboxResolver.loadRoot(resolutionRoot);
        CollectResult collectResult = toolboxResolver.collectDm(
                resolutionRoot.getArtifact(), resolutionRoot.getManagedDependencies(), verboseTree);
        collectResult
                .getRoot()
                .accept(new DependencyGraphDumper(
                        output::tell,
                        DependencyGraphDumper.defaultsWith(),
                        output.tool(
                                DependencyGraphDecorators.DmTreeDecorator.class,
                                DependencyGraphDecorators.defaultSupplier())));
        return Result.success(collectResult);
    }

    @Override
    public Result<Map<CollectResult, CollectResult>> dmTreeDiff(
            ResolutionRoot resolutionRoot1, ResolutionRoot resolutionRoot2, boolean verboseTree) throws Exception {
        CollectResult collectResult1 = toolboxResolver.collectDm(
                resolutionRoot1.getArtifact(), resolutionRoot1.getManagedDependencies(), verboseTree);
        CollectResult collectResult2 = toolboxResolver.collectDm(
                resolutionRoot2.getArtifact(), resolutionRoot2.getManagedDependencies(), verboseTree);
        new DependencyGraphComparator(
                        output::tell,
                        DependencyGraphDumper.defaultsWith(),
                        output.tool(
                                DependencyGraphDecorators.TreeDecorator.class,
                                DependencyGraphDecorators.defaultSupplier()))
                .compare(collectResult1.getRoot(), collectResult2.getRoot());
        return Result.success(Map.of(collectResult1, collectResult2));
    }

    @Override
    public Result<List<List<Artifact>>> dmTreeFind(
            ResolutionRoot resolutionRoot, boolean verboseTree, ArtifactMatcher artifactMatcher) throws Exception {
        output.suggest("Loading root of: {}", resolutionRoot.getArtifact());
        ResolutionRoot root = toolboxResolver.loadRoot(resolutionRoot);
        output.suggest("Collecting graph of: {}", resolutionRoot.getArtifact());
        CollectResult collectResult =
                toolboxResolver.collectDm(root.getArtifact(), root.getManagedDependencies(), verboseTree);
        PathRecordingDependencyVisitor pathRecordingDependencyVisitor = new PathRecordingDependencyVisitor(
                (node, parents) -> node.getArtifact() != null && artifactMatcher.test(node.getArtifact()));
        collectResult.getRoot().accept(pathRecordingDependencyVisitor);
        List<List<Artifact>> result = new ArrayList<>();
        if (!pathRecordingDependencyVisitor.getPaths().isEmpty()) {
            for (List<DependencyNode> path : pathRecordingDependencyVisitor.getPaths()) {
                result.add(path.stream().map(DependencyNode::getArtifact).collect(Collectors.toList()));
                String indent = "";
                for (DependencyNode node : path) {
                    output.tell(
                            "{}-> {}",
                            indent,
                            node.getDependency() != null ? node.getDependency() : node.getArtifact());
                    indent += "  ";
                }
            }
        }
        return Result.success(result);
    }

    @Override
    public Result<CollectResult> parentChildTree(ReactorLocator reactorLocator) {
        CollectResult collectResult = toolboxResolver.parentChildTree(reactorLocator);
        collectResult
                .getRoot()
                .accept(new DependencyGraphDumper(
                        output::tell,
                        DependencyGraphDumper.defaultsWith(),
                        output.tool(
                                DependencyGraphDecorators.ParentChildTreeDecorator.class,
                                DependencyGraphDecorators.defaultSupplier())));
        return Result.success(collectResult);
    }

    @Override
    public Result<CollectResult> subprojectTree(ReactorLocator reactorLocator) throws Exception {
        CollectResult collectResult = toolboxResolver.subprojectTree(reactorLocator);
        collectResult
                .getRoot()
                .accept(new DependencyGraphDumper(
                        output::tell,
                        DependencyGraphDumper.defaultsWith(),
                        output.tool(
                                DependencyGraphDecorators.SubprojectTreeDecorator.class,
                                DependencyGraphDecorators.defaultSupplier())));
        return Result.success(collectResult);
    }

    @Override
    public Result<Collection<DependencyNode>> projectDependencyTree(
            ReactorLocator reactorLocator,
            boolean showExternal,
            ArtifactMatcher excludeSubprojectsMatcher,
            DependencyMatcher excludeDependencyMatcher)
            throws IOException {
        List<DependencyNode> collectResult = toolboxResolver.projectDependencyTree(
                reactorLocator, showExternal, excludeSubprojectsMatcher, excludeDependencyMatcher);
        collectResult.forEach(r -> r.accept(new DependencyGraphDumper(
                output::tell,
                DependencyGraphDumper.defaultsWith(),
                output.tool(
                        DependencyGraphDecorators.ProjectDependenciesTreeDecorator.class,
                        DependencyGraphDecorators.defaultSupplier()))));
        return Result.success(collectResult);
    }

    @Override
    public Result<Map<ReactorLocator.ReactorProject, Collection<Dependency>>> projectDependencyGraph(
            ReactorLocator reactorLocator,
            boolean showExternal,
            ArtifactMatcher excludeSubprojectsMatcher,
            DependencyMatcher excludeDependencyMatcher,
            Path output)
            throws IOException {
        if (toolboxGraph != null) {
            return toolboxGraph.projectDependencyGraph(
                    reactorLocator, showExternal, excludeSubprojectsMatcher, excludeDependencyMatcher, output);
        } else {
            throw new IllegalStateException("Graphing is not available");
        }
    }

    @Override
    public Result<String> modelToString(Model model, boolean verbose) throws Exception {
        String result;
        if (verbose) {
            StringWriter sw = new StringWriter();
            MavenXpp3WriterEx mavenXpp3WriterEx = new MavenXpp3WriterEx();
            mavenXpp3WriterEx.setStringFormatter(new InputLocationStringFormatter());
            mavenXpp3WriterEx.write(sw, model);
            result = sw.toString().replaceAll(" \\{-->", " -->\n");
        } else {
            StringWriter sw = new StringWriter();
            new MavenXpp3Writer().write(sw, model);
            result = sw.toString();
        }
        return Result.success(result);
    }

    private static class InputLocationStringFormatter extends InputLocation.StringFormatter {
        @Override
        public String toString(InputLocation location) {
            InputSource source = location.getSource();
            String s = source.getModelId(); // by default, display modelId
            if (s.trim().isBlank() || s.contains("[unknown-version]")) {
                // unless it is blank or does not provide version information
                s = source.toString();
            }
            return " " + s + ((location.getLineNumber() >= 0) ? ", line " + location.getLineNumber() : "") + " {";
        }
    }

    @Override
    public Result<Model> effectiveModel(ResolutionRoot resolutionRoot) throws Exception {
        if (!resolutionRoot.isLoad()) {
            throw new IllegalArgumentException("only loaded roots can be shown as effective model");
        }
        return Result.success(
                toolboxResolver.readModel(resolutionRoot.getArtifact()).getEffectiveModel());
    }

    @Override
    public Result<Model> effectiveModel(ReactorLocator reactorLocator) throws Exception {
        requireNonNull(reactorLocator);
        return Result.success(reactorLocator.getSelectedOrCurrentProject().effectiveModel());
    }

    @Override
    public Result<Model> flattenBOM(Artifact artifact, ResolutionRoot resolutionRoot) throws Exception {
        requireNonNull(artifact);
        requireNonNull(resolutionRoot);
        ModelResponse response = toolboxResolver.readModel(resolutionRoot.getArtifact());
        Model resultModel = new MavenXpp3Reader()
                .read(new StringReader(
                        PomSuppliers.empty400(artifact.getGroupId(), artifact.getArtifactId(), artifact.getVersion())));
        resultModel.setPackaging("pom");
        resultModel.setDependencyManagement(new DependencyManagement());

        Model bomModel = response.getEffectiveModel();
        if (bomModel.getDependencyManagement() != null) {
            for (org.apache.maven.model.Dependency dependency :
                    bomModel.getDependencyManagement().getDependencies()) {
                resultModel.getDependencyManagement().addDependency(dependency);
            }
        }
        return Result.success(resultModel);
    }

    @Override
    public Result<Model> flattenBOM(Artifact artifact, ReactorLocator reactorLocator) throws Exception {
        requireNonNull(artifact);
        requireNonNull(reactorLocator);
        Model resultModel = new MavenXpp3Reader()
                .read(new StringReader(
                        PomSuppliers.empty400(artifact.getGroupId(), artifact.getArtifactId(), artifact.getVersion())));
        resultModel.setPackaging("pom");
        resultModel.setDependencyManagement(new DependencyManagement());

        Model bomModel = reactorLocator.getSelectedOrCurrentProject().effectiveModel();
        if (bomModel.getDependencyManagement() != null) {
            for (org.apache.maven.model.Dependency dependency :
                    bomModel.getDependencyManagement().getDependencies()) {
                resultModel.getDependencyManagement().addDependency(dependency);
            }
        }
        return Result.success(resultModel);
    }

    @Override
    public Map<String, RemoteRepository> getKnownSearchRemoteRepositories() {
        return knownSearchRemoteRepositories;
    }

    @Override
    public Result<Map<Artifact, Boolean>> exists(
            RemoteRepository remoteRepository,
            String gav,
            boolean pom,
            boolean sources,
            boolean javadoc,
            boolean signature,
            boolean allRequired,
            String repositoryVendor)
            throws IOException {
        HashMap<Artifact, Boolean> result = new HashMap<>();
        ArrayList<Artifact> missingOnes = new ArrayList<>();
        ArrayList<Artifact> existingOnes = new ArrayList<>();
        try (SearchBackend backend = toolboxSearchApi.getRemoteRepositoryBackend(
                context.repositorySystemSession(), remoteRepository, repositoryVendor)) {
            Artifact artifact = new DefaultArtifact(gav);
            boolean exists = toolboxSearchApi.exists(backend, artifact);
            result.put(artifact, exists);
            if (!exists) {
                missingOnes.add(artifact);
            } else {
                existingOnes.add(artifact);
            }

            BiConsumer<Artifact, Boolean> reporter = (a, e) -> {
                if (e) {
                    output.marker(Output.Verbosity.NORMAL)
                            .normal("Artifact {} ")
                            .outstanding("EXISTS")
                            .say(a);
                } else {
                    output.marker(Output.Verbosity.NORMAL)
                            .normal("Artifact {} ")
                            .scary("NOT EXISTS")
                            .say(a);
                }
            };

            reporter.accept(artifact, exists);
            if (pom && !"pom".equals(artifact.getExtension())) {
                Artifact poma = new SubArtifact(artifact, null, "pom");
                exists = toolboxSearchApi.exists(backend, poma);
                result.put(poma, exists);
                if (!exists && allRequired) {
                    missingOnes.add(poma);
                } else if (allRequired) {
                    existingOnes.add(poma);
                }
                reporter.accept(poma, exists);
            }
            if (sources) {
                Artifact sourcesa = new SubArtifact(artifact, "sources", "jar");
                exists = toolboxSearchApi.exists(backend, sourcesa);
                result.put(sourcesa, exists);
                if (!exists && allRequired) {
                    missingOnes.add(sourcesa);
                } else if (allRequired) {
                    existingOnes.add(sourcesa);
                }
                reporter.accept(sourcesa, exists);
            }
            if (javadoc) {
                Artifact javadoca = new SubArtifact(artifact, "javadoc", "jar");
                exists = toolboxSearchApi.exists(backend, javadoca);
                result.put(javadoca, exists);
                if (!exists && allRequired) {
                    missingOnes.add(javadoca);
                } else if (allRequired) {
                    existingOnes.add(javadoca);
                }
                reporter.accept(javadoca, exists);
            }
            if (signature) {
                Artifact signaturea = new SubArtifact(artifact, null, artifact.getExtension() + ".asc");
                exists = toolboxSearchApi.exists(backend, signaturea);
                result.put(signaturea, exists);
                if (!exists && allRequired) {
                    missingOnes.add(signaturea);
                } else if (allRequired) {
                    existingOnes.add(signaturea);
                }
                reporter.accept(signaturea, exists);
            }
        }
        output.tell("");
        output.marker(Output.Verbosity.TIGHT)
                .emphasize("Checked TOTAL of {} (existing: {} not existing: {})")
                .say(existingOnes.size() + missingOnes.size(), existingOnes.size(), missingOnes.size());
        return missingOnes.isEmpty() ? Result.success(result) : Result.failure("Missing artifacts");
    }

    @Override
    public Result<Map<String, Artifact>> identify(
            RemoteRepository remoteRepository, Collection<String> targets, boolean decorated) throws IOException {
        HashMap<String, String> sha1s = new HashMap<>();
        for (String target : targets) {
            Path tgt = Path.of(target);
            if (Files.exists(tgt)) {
                try {
                    output.tell("Calculating SHA1 of file {}", target);
                    MessageDigest sha1md = MessageDigest.getInstance("SHA-1");
                    byte[] buf = new byte[8192];
                    int read;
                    try (InputStream fis = Files.newInputStream(tgt)) {
                        read = fis.read(buf);
                        while (read != -1) {
                            sha1md.update(buf, 0, read);
                            read = fis.read(buf);
                        }
                    }
                    sha1s.put(target, HexFormat.of().formatHex(sha1md.digest()));
                } catch (NoSuchAlgorithmException e) {
                    throw new IllegalStateException("SHA1 MessageDigest unavailable", e);
                }
            } else {
                sha1s.put(target, target);
            }
        }

        Map<String, Artifact> result;
        try (SearchBackend backend =
                toolboxSearchApi.getSmoBackend(context.repositorySystemSession(), remoteRepository)) {
            result = toolboxSearchApi.identify(session(), backend, sha1s.values());
        }

        sha1s.forEach((key, value) -> {
            Artifact a = result.get(value);
            String hit = a != null ? a.toString() : "UNKNOWN";
            if (decorated) {
                if (!Objects.equals(key, value)) {
                    output.marker(Output.Verbosity.TIGHT)
                            .outstanding("{} ({}) = {}")
                            .say(value, key, hit);
                } else {
                    output.marker(Output.Verbosity.TIGHT).outstanding("{} = {}").say(value, hit);
                }
            } else {
                output.marker(Output.Verbosity.TIGHT).outstanding(hit).say();
            }
        });

        return result.isEmpty() ? Result.failure("No matches") : Result.success(result);
    }

    @Override
    public Result<List<Record>> list(
            RemoteRepository remoteRepository,
            String gavoid,
            String repositoryVendor,
            ArtifactVersionMatcher artifactVersionMatcher)
            throws IOException {
        ArrayList<Record> result = new ArrayList<>();
        try (SearchBackend backend = toolboxSearchApi.getRemoteRepositoryBackend(
                context.repositorySystemSession(), remoteRepository, repositoryVendor)) {
            String[] elements = gavoid.split(":");
            if (elements.length < 1 || elements.length > 3) {
                throw new IllegalArgumentException("Invalid gavoid");
            }

            Query query = fieldQuery(MAVEN.GROUP_ID, elements[0]);
            if (elements.length > 1) {
                query = and(query, fieldQuery(MAVEN.ARTIFACT_ID, elements[1]));
            }

            Predicate<String> versionPredicate = null;
            if (elements.length > 2) {
                try {
                    VersionConstraint versionConstraint = versionScheme.parseVersionConstraint(elements[2]);
                    if (versionConstraint.getRange() != null) {
                        versionPredicate = s -> {
                            try {
                                return versionConstraint.containsVersion(versionScheme.parseVersion(s));
                            } catch (InvalidVersionSpecificationException e) {
                                return false;
                            }
                        };
                    }
                } catch (InvalidVersionSpecificationException e) {
                    // ignore and continue as before
                }
                if (versionPredicate == null) {
                    query = and(query, fieldQuery(MAVEN.VERSION, elements[2]));
                }
            }
            if (artifactVersionMatcher != null) {
                Predicate<String> matcherPredicate = s -> {
                    try {
                        return artifactVersionMatcher.test(versionScheme.parseVersion(s));
                    } catch (InvalidVersionSpecificationException e) {
                        return false;
                    }
                };
                versionPredicate = versionPredicate == null ? matcherPredicate : versionPredicate.and(matcherPredicate);
            }
            SearchRequest searchRequest = new SearchRequest(query);
            SearchResponse searchResponse = backend.search(searchRequest);

            for (Record record : searchResponse.getPage()) {
                if (versionPredicate != null
                        && record.hasField(MAVEN.VERSION)
                        && !versionPredicate.test(record.getValue(MAVEN.VERSION))) {
                    continue;
                }
                Record enriched = enrichRecord(backend, record);
                result.add(enriched);
                toolboxSearchApi.renderGavoid(List.of(enriched), null).forEach(output::tell);
            }
        }
        return Result.success(result);
    }

    /**
     * If record is a well-formed artifact (has G, A and V; extension defaults to "jar" as in Maven), looks it up by
     * itself, as backend returns more details (like last updated timestamp) for exact artifact queries, and copies the
     * timestamp onto the passed in record. Otherwise, or if lookup yields nothing, returns the passed in record as is.
     */
    private Record enrichRecord(SearchBackend backend, Record record) throws IOException {
        if (record.getLastUpdated() != null
                || !record.hasField(MAVEN.GROUP_ID)
                || !record.hasField(MAVEN.ARTIFACT_ID)
                || !record.hasField(MAVEN.VERSION)) {
            return record;
        }
        String version = record.getValue(MAVEN.VERSION);
        Artifact artifact = new DefaultArtifact(
                record.getValue(MAVEN.GROUP_ID),
                record.getValue(MAVEN.ARTIFACT_ID),
                record.hasField(MAVEN.CLASSIFIER) ? record.getValue(MAVEN.CLASSIFIER) : null,
                record.hasField(MAVEN.FILE_EXTENSION) ? record.getValue(MAVEN.FILE_EXTENSION) : "jar",
                version);
        SearchResponse response = backend.search(new SearchRequest(toolboxSearchApi.toRrQuery(artifact)));
        if (response.getCurrentHits() > 0 && response.getPage().get(0).getLastUpdated() != null) {
            return new Record(
                    record.getBackendId(),
                    record.getRepositoryId(),
                    record.getUid(),
                    response.getPage().get(0).getLastUpdated(),
                    record.getFields());
        }
        return record;
    }

    @Override
    public Result<List<Artifact>> search(RemoteRepository remoteRepository, String expression) throws IOException {
        ArrayList<Artifact> result = new ArrayList<>();
        try (SearchBackend backend =
                toolboxSearchApi.getSmoBackend(context.repositorySystemSession(), remoteRepository)) {
            String expr = normalizeSearchExpression(expression);
            Query query;
            try {
                // only a single token may be coordinates (g:a:v...)
                query = expr.contains(" ") ? query(expr) : toolboxSearchApi.toSmoQuery(new DefaultArtifact(expr));
            } catch (IllegalArgumentException e) {
                query = query(expr);
            }
            SearchRequest searchRequest = new SearchRequest(query);
            SearchResponse searchResponse = backend.search(searchRequest);

            Collection<Artifact> artifacts =
                    toolboxSearchApi.renderArtifacts(session(), searchResponse.getPage(), null);
            for (Artifact artifact : artifacts) {
                result.add(artifact);
                output.tell(artifact.toString());
                output.suggest(artifact.getProperties().toString());
            }
            while (searchResponse.getCurrentHits() > 0) {
                searchResponse =
                        backend.search(searchResponse.getSearchRequest().nextPage());
                artifacts = toolboxSearchApi.renderArtifacts(session(), searchResponse.getPage(), null);
                for (Artifact artifact : artifacts) {
                    result.add(artifact);
                    output.tell(artifact.toString());
                    output.suggest(artifact.getProperties().toString());
                }
            }
        }
        return Result.success(result);
    }

    private static final Set<String> SMO_FIELDS = Set.of("g", "a", "v", "l", "p", "c", "fc", "1", "ec", "id", "tags");

    /**
     * Central search rejects implicit operators (space separated terms) and colons that are not field prefixes,
     * so {@code g:a} becomes {@code g:.. AND a:..} and bare terms are AND-ed, unless user used operators or quotes.
     */
    static String normalizeSearchExpression(String expression) {
        String expr = requireNonNull(expression, "expression").trim();
        if (expr.contains("\"")) {
            return expr;
        }
        String[] terms = expr.split("\\s+");
        if (terms.length > 1) {
            boolean explicit = Arrays.stream(terms).anyMatch(t -> t.equals("AND") || t.equals("OR") || t.equals("NOT"));
            return explicit ? expr : String.join(" AND ", terms);
        }
        String[] parts = expr.split(":", -1);
        if (parts.length == 2 && !SMO_FIELDS.contains(parts[0])) {
            return "g:" + parts[0] + " AND a:" + parts[1];
        }
        return expr;
    }

    @Override
    public Result<Boolean> verify(RemoteRepository remoteRepository, String gav, String sha1, String repositoryVendor)
            throws IOException {
        try (SearchBackend backend = toolboxSearchApi.getRemoteRepositoryBackend(
                context.repositorySystemSession(), remoteRepository, repositoryVendor)) {
            Artifact artifact = new DefaultArtifact(gav);
            boolean verified = toolboxSearchApi.verify(backend, new DefaultArtifact(gav), sha1);
            output.tell("Artifact SHA1({})={}: {}", artifact, sha1, verified ? "MATCHED" : "NOT MATCHED");
            return Result.success(verified);
        }
    }

    // Various

    @Override
    public Result<Float> libYear(
            String subject,
            ResolutionScope resolutionScope,
            ResolutionRoot resolutionRoot,
            boolean transitive,
            boolean upToDate,
            Predicate<Version> versionPredicate,
            BiFunction<Artifact, List<Version>, String> artifactVersionSelector,
            String repositoryVendor)
            throws Exception {
        ArrayList<SearchBackend> searchBackends = new ArrayList<>();
        for (RemoteRepository remoteRepository : context.remoteRepositories()) {
            searchBackends.add(toolboxSearchApi.getRemoteRepositoryBackend(
                    context.repositorySystemSession(), remoteRepository, repositoryVendor));
        }

        LibYearSink sink = LibYearSink.libYear(
                output,
                subject,
                context,
                toolboxResolver,
                toolboxSearchApi,
                upToDate,
                versionPredicate,
                artifactVersionSelector,
                searchBackends);
        try (sink) {
            try {
                ArrayList<Artifact> artifacts = new ArrayList<>();
                ResolutionRoot root = toolboxResolver.loadRoot(resolutionRoot);
                if (transitive) {
                    CollectResult collectResult = toolboxResolver.collect(
                            resolutionScope,
                            root.getArtifact(),
                            root.getDependencies(),
                            root.getManagedDependencies(),
                            false);
                    collectResult.getRoot().accept(new DependencyVisitor() {
                        @Override
                        public boolean visitEnter(DependencyNode node) {
                            if (node != collectResult.getRoot()) {
                                artifacts.add(node.getArtifact());
                            }
                            return true;
                        }

                        @Override
                        public boolean visitLeave(DependencyNode node) {
                            return true;
                        }
                    });
                } else {
                    artifacts.addAll(resolutionRoot.getDependencies().stream()
                            .map(this::toArtifact)
                            .toList());
                }
                sink.accept(artifacts);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
        return Result.success(sink.getTotalLibyear());
    }

    @Override
    public Result<Map<Artifact, List<Version>>> versions(
            String context,
            Source<Artifact> artifactSource,
            Predicate<Version> versionPredicate,
            BiFunction<Artifact, List<Version>, String> versionSelector,
            Duration cooldown)
            throws Exception {
        List<Artifact> artifacts = artifactSource.get().toList();
        HashMap<Artifact, List<Version>> result = new HashMap<>();
        output.marker(Output.Verbosity.NORMAL)
                .emphasize("Checking newest versions of {} ({})")
                .say(context, artifacts.size());
        if (cooldown != null && this.context.repositorySystemSession().isOffline()) {
            throw new IllegalStateException("Cooldown cannot be evaluated offline: publish dates need remote access");
        }
        ArrayList<SearchBackend> searchBackends = new ArrayList<>();
        try {
            if (cooldown != null) {
                for (RemoteRepository remoteRepository : this.context.remoteRepositories()) {
                    if (!ToolboxSearchApiImpl.isHttp(remoteRepository)) {
                        output.chatter("Publish dates are not available from {}", remoteRepository);
                        continue;
                    }
                    searchBackends.add(toolboxSearchApi.getRemoteRepositoryBackend(
                            this.context.repositorySystemSession(), remoteRepository, null));
                }
            }
            versions(artifacts, versionPredicate, versionSelector, cooldown, searchBackends, result);
        } finally {
            for (SearchBackend searchBackend : searchBackends) {
                searchBackend.close();
            }
        }
        return Result.success(result);
    }

    private void versions(
            List<Artifact> artifacts,
            Predicate<Version> versionPredicate,
            BiFunction<Artifact, List<Version>, String> versionSelector,
            Duration cooldown,
            List<SearchBackend> searchBackends,
            Map<Artifact, List<Version>> result)
            throws Exception {
        Instant cutoff = cooldown != null ? Instant.now().minus(cooldown) : null;
        for (Artifact artifact : artifacts) {
            List<Version> all = new ArrayList<>(toolboxResolver.findAllVersions(artifact, versionPredicate));
            List<Version> newer = new ArrayList<>(toolboxResolver.findNewerVersions(artifact, versionPredicate));
            if (cutoff != null) {
                // older versions are not checked: they cannot be update targets; a range may leave out newest ones
                List<Version> candidates =
                        newer.isEmpty() && !artifact.getVersion().contains(",")
                                ? List.of()
                                : all.stream()
                                        .filter(v -> newer.isEmpty() || v.compareTo(newer.get(0)) >= 0)
                                        .toList();
                List<Version> young = new ArrayList<>();
                for (Version version : candidates) {
                    Instant published = publishDate(searchBackends, artifact.setVersion(version.toString()));
                    if (published != null && published.isAfter(cutoff)) {
                        young.add(version);
                    }
                }
                if (!young.isEmpty()) {
                    output.marker(Output.Verbosity.SUGGEST)
                            .detail("  Ignored due to cooldown: {}")
                            .say(young.stream().map(Object::toString).collect(Collectors.joining(", ")));
                    all.removeAll(young);
                    newer.removeAll(young);
                }
            }
            result.put(artifact, newer);
            if (!all.isEmpty()) {
                String selected = versionSelector.apply(artifact, all);
                boolean changed = !Objects.equals(selected, artifact.getVersion());
                if (changed) {
                    output.marker(Output.Verbosity.NORMAL)
                            .scary("* {} -> {}")
                            .say(ArtifactIdUtils.toId(artifact), selected);
                    output.marker(Output.Verbosity.SUGGEST)
                            .detail("  Available newer: {}")
                            .say(newer.stream().map(Object::toString).collect(Collectors.joining(", ")));
                    output.marker(Output.Verbosity.SUGGEST)
                            .detail("  Available all: {}")
                            .say(all.stream().map(Object::toString).collect(Collectors.joining(", ")));
                    continue;
                }
            }
            output.marker(Output.Verbosity.NORMAL)
                    .outstanding("* {} is up to date")
                    .say(ArtifactIdUtils.toId(artifact));
        }
    }

    private Instant publishDate(List<SearchBackend> searchBackends, Artifact artifact) throws IOException {
        String key = ArtifactIdUtils.toId(artifact);
        Instant published = publishDates.get(key);
        if (published == null) {
            published = toolboxSearchApi.publishDate(searchBackends, artifact);
            if (published != null) {
                publishDates.put(key, published);
            }
        }
        return published;
    }

    // non-artifacts

    @Override
    public Result<String> httpGet(
            RemoteRepository source, boolean useRoot, boolean unpack, Path destination, Map<String, String> checksums)
            throws IOException {
        requireNonNull(source);
        requireNonNull(destination);
        requireNonNull(checksums);
        HttpClientBuilder builder = new MavenHttpClient4Factory(context).createResolutionClient(source);

        try (CloseableHttpClient client = builder.build()) {
            HttpGet httpGet = new HttpGet(source.getUrl());
            try (CloseableHttpResponse response = client.execute(httpGet)) {
                HttpEntity entity = response.getEntity();
                if (response.getStatusLine().getStatusCode() < 299 && entity != null) {
                    if (unpack) {
                        Files.createDirectories(destination);
                        String filename = detectFilename(source.getUrl());
                        Path target = destination.resolve(filename);
                        try {
                            try (FileUtils.CollocatedTempFile result = FileUtils.newTempFile(target, false)) {
                                try (OutputStream out = Files.newOutputStream(result.getPath())) {
                                    entity.writeTo(out);
                                    result.move();
                                }
                            }
                            if (!enforceChecksums(target, checksums)) {
                                Files.deleteIfExists(target);
                                return Result.failure("Checksum mismatch");
                            }
                            Files.createDirectories(destination);
                            UnArchiver.builder().useRoot(useRoot).build().unarchive(target, destination);
                        } finally {
                            Files.deleteIfExists(target);
                        }
                    } else {
                        Files.createDirectories(destination.getParent());
                        try (FileUtils.CollocatedTempFile result = FileUtils.newTempFile(destination, false)) {
                            try (OutputStream out = Files.newOutputStream(result.getPath())) {
                                entity.writeTo(out);
                                result.move();
                            }
                        }
                        if (!enforceChecksums(destination, checksums)) {
                            Files.deleteIfExists(destination);
                            return Result.failure("Checksum mismatch");
                        }
                    }
                    return Result.success(
                            destination.toAbsolutePath().normalize().toString());
                } else {
                    return Result.failure("Nothing to download (or refused)");
                }
            }
        }
    }

    /**
     * Returns detected filename from URI.
     */
    private static String detectFilename(String resourceUri) {
        String path = URI.create(resourceUri).getPath();
        if (path != null) {
            int lastSlash = path.lastIndexOf('/');
            if (lastSlash >= 0) {
                return path.substring(lastSlash + 1);
            }
        }
        return "unknown";
    }

    /**
     * Returns detected and known, most common extensions, if detected, otherwise {@code ".tmp"}.
     * Leading dot is always present.
     */
    private static String detectExtension(String resourceUri) {
        String path = URI.create(resourceUri).getPath();
        if (path != null) {
            int lastSlash = path.lastIndexOf('/');
            if (lastSlash >= 0) {
                String filename = path.substring(lastSlash + 1);
                int lastDot = filename.lastIndexOf('.');
                if (lastDot >= 0) {
                    int tar = filename.indexOf(".tar");
                    if (tar > 0) {
                        return filename.substring(tar);
                    } else {
                        return filename.substring(lastDot);
                    }
                }
            }
        }
        return ".tmp";
    }

    private boolean enforceChecksums(Path content, Map<String, String> expectedChecksums) throws IOException {
        Optional<ChecksumAlgorithmFactorySelector> so = context.lookup().lookup(ChecksumAlgorithmFactorySelector.class);
        if (so.isEmpty() && !expectedChecksums.isEmpty()) {
            throw new IllegalStateException("Checksum enforcement required but have no access to checksum selector");
        }
        boolean result = true;
        if (!expectedChecksums.isEmpty()) {
            Map<String, String> calculatedChecksums = ChecksumAlgorithmHelper.calculate(
                    content.toFile(), so.orElseThrow().selectList(expectedChecksums.keySet()));
            for (Map.Entry<String, String> entry : expectedChecksums.entrySet()) {
                String calculated = calculatedChecksums.get(entry.getKey());
                if (!Objects.equals(entry.getValue(), calculated)) {
                    result = false;
                    output.error(
                            "Checksum mismatch for {}: expected {} but calculated {}",
                            entry.getKey(),
                            entry.getValue(),
                            calculated);
                }
            }
            if (result) {
                output.tell("Checksums verified: {}", expectedChecksums.keySet());
            }
        }
        return result;
    }

    // POM editing

    @Override
    public EditSession createEditSession(Path pom, boolean dryRun) throws IOException {
        if (dryRun) {
            FileUtils.TempFile tempFile = FileUtils.newTempFile();
            if (Files.exists(pom)) {
                Files.copy(pom, tempFile.getPath(), StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.delete(tempFile.getPath()); // editors create content if file does not exist
            }
            return new EditSession() {
                @Override
                public void edit(Editor editor) throws IOException {
                    editor.accept(tempFile.getPath());
                }

                @Override
                public void close() throws IOException {
                    tempFile.close();
                    output.tell("Dry run: {} left unchanged", pom);
                }
            };
        }
        return new EditSession() {
            private final FileUtils.CollocatedTempFile ctf = FileUtils.newTempFile(pom, true);
            private final AtomicBoolean failed = new AtomicBoolean(false);

            @Override
            public void edit(Editor editor) throws IOException {
                try {
                    editor.accept(ctf.getPath());
                } catch (IOException e) {
                    failed.set(true);
                    throw e;
                }
            }

            @Override
            public void close() throws IOException {
                if (!failed.get()) {
                    ctf.move();
                }
                ctf.close();
            }
        };
    }

    @Override
    public Result<List<Artifact>> editPom(
            EditSession es, PomOpSubject subject, Op op, Source<Artifact> artifacts, String profileId)
            throws Exception {
        AtomicReference<Result<List<Artifact>>> result = new AtomicReference<>(null);
        es.edit(pom -> {
            try (PomTransformerSink sink = PomTransformerSink.transform(output, pom, subject, op, profileId)) {
                List<Artifact> res = artifacts.get().collect(Collectors.toList());
                sink.accept(res);
                result.set(Result.success(res));
            }
        });
        return result.get();
    }

    @Override
    public Result<Boolean> editPom(EditSession es, List<Consumer<PomEditor>> transformers) throws Exception {
        es.edit(pom -> {
            PomEditor pomEditor = new PomEditor(Document.of(pom));
            for (Consumer<PomEditor> transformer : transformers) {
                transformer.accept(pomEditor);
            }
            Files.writeString(pom, pomEditor.toXml());
        });
        return Result.success(true);
    }

    @Override
    public Path extensionsPath(ExtensionsScope scope) {
        return switch (scope) {
            case PROJECT -> throw new IllegalStateException("Project scope is not supported");
            case USER -> context.mavenUserHome().basedir().resolve("extensions.xml");
            case INSTALL -> context.mavenSystemHome().conf().resolve("extensions.xml");
        };
    }

    @Override
    public Result<List<Artifact>> listExtensions(Path extensions) throws Exception {
        requireNonNull(extensions, "extensions");
        if (Files.isRegularFile(extensions)) {
            return Result.success(new ExtensionsEditor(Document.of(extensions))
                    .listExtensions().stream().map(DOMTripUtils::toResolver).toList());
        }
        return Result.failure("File does not exists");
    }

    @Override
    public Result<List<Artifact>> editExtensions(EditSession es, Op op, Source<Artifact> artifacts) throws Exception {
        AtomicReference<Result<List<Artifact>>> result = new AtomicReference<>(null);
        es.edit(pom -> {
            try (ExtensionsTransformerSink sink = ExtensionsTransformerSink.transform(output, pom, op)) {
                List<Artifact> res = artifacts.get().collect(Collectors.toList());
                sink.accept(res);
                result.set(Result.success(res));
            }
        });
        return result.get();
    }

    // Utils

    public static String humanReadableByteCountBin(long bytes) {
        long absB = bytes == Long.MIN_VALUE ? Long.MAX_VALUE : Math.abs(bytes);
        if (absB < 1024) {
            return bytes + " B";
        }
        long value = absB;
        CharacterIterator ci = new StringCharacterIterator("KMGTPE");
        for (int i = 40; i >= 0 && absB > 0xfffccccccccccccL >> i; i -= 10) {
            value >>= 10;
            ci.next();
        }
        value *= Long.signum(bytes);
        return "%.1f %ciB".formatted(value / 1024.0, ci.current());
    }

    public static String discoverArtifactVersion(String groupId, String artifactId, String defVal) {
        Map<String, String> mavenPomProperties = loadPomProperties(groupId, artifactId);
        String versionString = mavenPomProperties.getOrDefault("version", "").trim();
        if (!versionString.startsWith("${")) {
            return versionString;
        }
        return defVal;
    }

    public static Map<String, String> loadPomProperties(String groupId, String artifactId) {
        return loadClasspathProperties("/META-INF/maven/" + groupId + "/" + artifactId + "/pom.properties");
    }

    public static Map<String, String> loadClasspathProperties(String resource) {
        final Properties props = new Properties();
        try (InputStream is = RuntimeSupport.class.getResourceAsStream(resource)) {
            if (is != null) {
                props.load(is);
            }
        } catch (IOException e) {
            // fall through
        }
        return props.entrySet().stream()
                .collect(toMap(
                        e -> String.valueOf(e.getKey()),
                        e -> String.valueOf(e.getValue()),
                        (prev, next) -> next,
                        HashMap::new));
    }

    public static Artifact source(Artifact artifact, boolean external) {
        return addProperty(artifact, "source", external ? "external" : "internal");
    }

    public static Artifact origin(Artifact artifact, ArtifactRepository artifactRepository) {
        if (artifactRepository == null) {
            return artifact;
        }
        return addProperty(artifact, "origin", artifactRepository.getId());
    }

    public static Artifact addProperty(Artifact artifact, String key, String value) {
        return addProperties(artifact, Map.of(key, value));
    }

    public static Artifact addProperties(Artifact artifact, Map<String, String> properties) {
        HashMap<String, String> props = new HashMap<>(artifact.getProperties());
        props.putAll(properties);
        return artifact.setProperties(props);
    }
}
