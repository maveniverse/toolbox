/*
 * Copyright (c) 2023-2026 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.toolbox.plugin.mp;

import eu.maveniverse.maven.toolbox.plugin.MPMojoSupport;
import eu.maveniverse.maven.toolbox.shared.ArtifactVersionMatcher;
import eu.maveniverse.maven.toolbox.shared.ArtifactVersionSelector;
import eu.maveniverse.maven.toolbox.shared.DependencyMatcher;
import eu.maveniverse.maven.toolbox.shared.ResolutionRoot;
import eu.maveniverse.maven.toolbox.shared.Result;
import eu.maveniverse.maven.toolbox.shared.ToolboxCommando;
import java.util.List;
import java.util.Map;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.version.Version;

/**
 * Lists available versions of Maven Project dependencies.
 */
@Mojo(name = "dependency-versions", threadSafe = true)
public class DependencyVersionsMojo extends MPMojoSupport {
    /**
     * The dependency matcher spec.
     */
    @Parameter(property = "depSpec", defaultValue = "any()")
    private String depSpec;

    /**
     * Artifact version matcher spec string, default is 'any()'.
     */
    @Parameter(property = "artifactVersionMatcherSpec", defaultValue = "any()")
    private String artifactVersionMatcherSpec;

    /**
     * Artifact version selector spec string to select the version from candidates, default is 'contextualSnapshotsAndPreviews()'.
     */
    @Parameter(property = "artifactVersionSelectorSpec", defaultValue = "contextualSnapshotsAndPreviews()")
    private String artifactVersionSelectorSpec;

    /**
     * Cooldown as ISO-8601 duration (like 'P7D'): newer versions published less than this ago are ignored. Not set by default.
     */
    @Parameter(property = "cooldown")
    private String cooldown;

    /**
     * Perform check for effective POM (including all DM entries imported from BOMs as well).
     */
    @Parameter(property = "effective", defaultValue = "false")
    private boolean effective;

    /**
     * Apply results to POM.
     */
    @Parameter(property = "apply")
    private boolean apply;

    @Override
    protected Result<Boolean> doExecute() throws Exception {
        ToolboxCommando toolboxCommando = getToolboxCommando();
        DependencyMatcher dependencyMatcher = toolboxCommando.parseDependencyMatcherSpec(depSpec);
        ArtifactVersionMatcher artifactVersionMatcher =
                toolboxCommando.parseArtifactVersionMatcherSpec(artifactVersionMatcherSpec);
        ArtifactVersionSelector artifactVersionSelector =
                toolboxCommando.parseArtifactVersionSelectorSpec(artifactVersionSelectorSpec);

        Result<Map<Artifact, List<Version>>> managedDependencies = toolboxCommando.versions(
                "managed dependencies",
                () -> projectManagedDependenciesAsResolutionRoots(effective, dependencyMatcher).stream()
                        .map(ResolutionRoot::getArtifact),
                artifactVersionMatcher,
                artifactVersionSelector,
                parseDuration(cooldown));
        Result<Map<Artifact, List<Version>>> dependencies = toolboxCommando.versions(
                "dependencies",
                () -> projectDependenciesAsResolutionRoots(dependencyMatcher).stream()
                        .map(ResolutionRoot::getArtifact),
                artifactVersionMatcher,
                artifactVersionSelector,
                parseDuration(cooldown));

        if (apply) {
            List<Artifact> managedDependenciesUpdates = toolboxCommando.calculateUpdates(
                    managedDependencies.getData().orElseThrow(), artifactVersionSelector);
            List<Artifact> dependenciesUpdates =
                    toolboxCommando.calculateUpdates(dependencies.getData().orElseThrow(), artifactVersionSelector);
            if (!managedDependenciesUpdates.isEmpty() || !dependenciesUpdates.isEmpty()) {
                try (ToolboxCommando.EditSession editSession = toolboxCommando.createEditSession(
                        mavenProject.getModel().getPomFile().toPath(), dryRun)) {
                    if (!managedDependenciesUpdates.isEmpty()) {
                        toolboxCommando.editPom(
                                editSession,
                                ToolboxCommando.PomOpSubject.MANAGED_DEPENDENCIES,
                                ToolboxCommando.Op.UPDATE,
                                managedDependenciesUpdates::stream);
                    }
                    if (!dependenciesUpdates.isEmpty()) {
                        toolboxCommando.editPom(
                                editSession,
                                ToolboxCommando.PomOpSubject.DEPENDENCIES,
                                ToolboxCommando.Op.UPDATE,
                                dependenciesUpdates::stream);
                    }
                }
            }
        }
        return Result.success(true);
    }
}
