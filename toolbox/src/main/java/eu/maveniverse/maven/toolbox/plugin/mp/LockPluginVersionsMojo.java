/*
 * Copyright (c) 2023-2026 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.toolbox.plugin.mp;

import static eu.maveniverse.maven.toolbox.shared.internal.domtrip.DOMTripUtils.toDomTrip;

import eu.maveniverse.domtrip.maven.PomEditor;
import eu.maveniverse.maven.toolbox.plugin.MPPluginMojoSupport;
import eu.maveniverse.maven.toolbox.shared.ArtifactMatcher;
import eu.maveniverse.maven.toolbox.shared.ArtifactVersionMatcher;
import eu.maveniverse.maven.toolbox.shared.ArtifactVersionSelector;
import eu.maveniverse.maven.toolbox.shared.ResolutionRoot;
import eu.maveniverse.maven.toolbox.shared.Result;
import eu.maveniverse.maven.toolbox.shared.ToolboxCommando;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.util.artifact.ArtifactIdUtils;
import org.eclipse.aether.version.Version;
import picocli.CommandLine;

/**
 * Locks available versions of Maven Project used plugins.
 *
 * <p>This mojo intentionally collects plugins from the effective main build of all projects in the
 * reactor (plugins of inactive profiles are not included), and consolidates their locked versions
 * into the root project's {@code <pluginManagement>} section. The goal is a single authoritative
 * lock entry per plugin GA regardless of which scope (main build or profile) declared it. For
 * scope-preserving plugin version updates (writing profile-declared updates back into the profile),
 * see {@link PluginVersionsMojo}.</p>
 */
@Mojo(name = "lock-plugin-versions", aggregator = true, threadSafe = true)
public class LockPluginVersionsMojo extends MPPluginMojoSupport {
    /**
     * The plugin matcher spec.
     */
    @Parameter(property = "artifactMatcherSpec", defaultValue = "any()")
    private String artifactMatcherSpec;

    /**
     * Artifact version matcher spec string, default is 'noSnapshotsAndPreviews()'.
     */
    @Parameter(property = "artifactVersionMatcherSpec", defaultValue = "noSnapshotsAndPreviews()")
    private String artifactVersionMatcherSpec;

    /**
     * Artifact version selector spec string to select the version from candidates, default is 'last()'.
     */
    @CommandLine.Option(
            names = {"--artifactVersionSelectorSpec"},
            defaultValue = "last()",
            description = "Artifact version selector spec (default 'last()')")
    @Parameter(property = "artifactVersionSelectorSpec", defaultValue = "last()")
    private String artifactVersionSelectorSpec;

    /**
     * Cooldown as ISO-8601 duration (like 'P7D'): newer versions published less than this ago are ignored. Not set by default.
     */
    @CommandLine.Option(
            names = {"--cooldown"},
            description =
                    "Cooldown as ISO-8601 duration (like 'P7D'): newer versions published less than this ago are ignored. Not set by default.")
    @Parameter(property = "cooldown")
    private String cooldown;

    /**
     * Apply results to POM.
     */
    @Parameter(property = "apply")
    private boolean apply;

    @Override
    protected Result<Boolean> doExecute() throws Exception {
        ToolboxCommando toolboxCommando = getToolboxCommando();
        ArtifactMatcher artifactMatcher = toolboxCommando.parseArtifactMatcherSpec(artifactMatcherSpec);
        ArtifactVersionMatcher artifactVersionMatcher =
                toolboxCommando.parseArtifactVersionMatcherSpec(artifactVersionMatcherSpec);
        ArtifactVersionSelector artifactVersionSelector =
                toolboxCommando.parseArtifactVersionSelectorSpec(artifactVersionSelectorSpec);

        Map<Artifact, List<Version>> allPlugins = new HashMap<>();
        for (MavenProject project : mavenSession.getProjects()) {
            Result<Map<Artifact, List<Version>>> managedPlugins = toolboxCommando.versions(
                    "managed plugins",
                    () -> allManagedPluginsAsResolutionRoots(toolboxCommando, project).stream()
                            .map(ResolutionRoot::getArtifact)
                            .filter(artifactMatcher),
                    artifactVersionMatcher,
                    artifactVersionSelector,
                    parseDuration(cooldown));
            if (managedPlugins.isSuccess()) {
                allPlugins.putAll(managedPlugins.getData().orElseThrow());
            } else {
                return Result.failure(managedPlugins.getMessage());
            }
            Result<Map<Artifact, List<Version>>> plugins = toolboxCommando.versions(
                    "plugins",
                    () -> allPluginsAsResolutionRoots(toolboxCommando, project).stream()
                            .map(ResolutionRoot::getArtifact)
                            .filter(artifactMatcher),
                    artifactVersionMatcher,
                    artifactVersionSelector,
                    parseDuration(cooldown));
            if (plugins.isSuccess()) {
                allPlugins.putAll(plugins.getData().orElseThrow());
            } else {
                return Result.failure(plugins.getMessage());
            }
        }

        if (apply) {
            List<Artifact> latest = toolboxCommando.calculateLatest(allPlugins, artifactVersionSelector);
            Map<String, Set<String>> conflicts = conflictingVersions(latest);
            conflicts.forEach((plugin, versions) ->
                    getOutput().warn("Not locking {}: projects need different versions {}", plugin, versions));
            List<Artifact> pluginsUpdates = latest.stream()
                    .filter(a -> !conflicts.containsKey(ArtifactIdUtils.toVersionlessId(a)))
                    .toList();
            if (!pluginsUpdates.isEmpty()) {
                try (ToolboxCommando.EditSession editSession = toolboxCommando.createEditSession(
                        mavenProject.getModel().getPomFile().toPath(), dryRun)) {
                    toolboxCommando.editPom(
                            editSession,
                            ToolboxCommando.PomOpSubject.MANAGED_PLUGINS,
                            ToolboxCommando.Op.UPSERT,
                            pluginsUpdates::stream);
                }
                for (MavenProject project : mavenSession.getProjects()) {
                    try (ToolboxCommando.EditSession editSession = toolboxCommando.createEditSession(
                            project.getModel().getPomFile().toPath(), dryRun)) {
                        toolboxCommando.editPom(editSession, toConsumers(pluginsUpdates));
                    }
                }
            }
        }
        return Result.success(true);
    }

    /**
     * Plugins for which there is no single version to lock, as root would override version of some project.
     */
    static Map<String, Set<String>> conflictingVersions(List<Artifact> plugins) {
        Map<String, Set<String>> versions = new TreeMap<>();
        plugins.forEach(a -> versions.computeIfAbsent(ArtifactIdUtils.toVersionlessId(a), k -> new TreeSet<>())
                .add(a.getVersion()));
        versions.values().removeIf(v -> v.size() == 1);
        return versions;
    }

    private List<Consumer<PomEditor>> toConsumers(List<Artifact> pluginsUpdates) {
        ArrayList<Consumer<PomEditor>> consumers = new ArrayList<>(pluginsUpdates.size());
        for (Artifact artifact : pluginsUpdates) {
            consumers.add(s -> s.plugins().deletePluginVersion(toDomTrip(artifact)));
        }
        return consumers;
    }
}
