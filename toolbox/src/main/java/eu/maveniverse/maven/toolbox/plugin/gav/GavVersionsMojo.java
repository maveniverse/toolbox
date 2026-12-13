/*
 * Copyright (c) 2023-2026 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.toolbox.plugin.gav;

import static eu.maveniverse.maven.toolbox.shared.input.StringSlurper.slurp;

import eu.maveniverse.maven.toolbox.plugin.GavMojoSupport;
import eu.maveniverse.maven.toolbox.shared.Result;
import eu.maveniverse.maven.toolbox.shared.ToolboxCommando;
import java.util.List;
import java.util.Map;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.version.Version;
import picocli.CommandLine;

/**
 * Lists available versions for Maven Artifacts.
 */
@CommandLine.Command(name = "versions", description = "Lists available versions for artifacts.")
@Mojo(name = "gav-versions", requiresProject = false, threadSafe = true)
public class GavVersionsMojo extends GavMojoSupport {
    /**
     * The comma separated GAVs.
     */
    @CommandLine.Parameters(index = "0", description = "The comma separated GAVs", arity = "1")
    @Parameter(property = "gav", required = true)
    private String gav;

    /**
     * Artifact version matcher spec string to filter version candidates, default is 'any()'.
     */
    @CommandLine.Option(
            names = {"--artifactVersionMatcherSpec"},
            defaultValue = "any()",
            description = "Artifact version matcher spec (default 'any()')")
    @Parameter(property = "artifactVersionMatcherSpec", defaultValue = "any()")
    private String artifactVersionMatcherSpec;

    /**
     * Artifact version selector spec string to select the version from candidates, default is 'contextualSnapshotsAndPreviews()'.
     */
    @CommandLine.Option(
            names = {"--artifactVersionSelectorSpec"},
            defaultValue = "contextualSnapshotsAndPreviews()",
            description = "Artifact version selector spec (default 'contextualSnapshotsAndPreviews()')")
    @Parameter(property = "artifactVersionSelectorSpec", defaultValue = "contextualSnapshotsAndPreviews()")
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

    @Override
    protected Result<Map<Artifact, List<Version>>> doExecute() throws Exception {
        ToolboxCommando toolboxCommando = getToolboxCommando();
        return toolboxCommando.versions(
                "GAV",
                () -> slurp(gav).stream().map(DefaultArtifact::new),
                toolboxCommando.parseArtifactVersionMatcherSpec(artifactVersionMatcherSpec),
                toolboxCommando.parseArtifactVersionSelectorSpec(artifactVersionSelectorSpec),
                parseDuration(cooldown));
    }
}
