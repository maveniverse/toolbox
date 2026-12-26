/*
 * Copyright (c) 2023-2024 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.toolbox.plugin.mp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.junit.jupiter.api.Test;

public class LockPluginVersionsMojoTest {
    @Test
    void conflictingVersions() {
        assertEquals(
                Map.of("g:a:jar", Set.of("1.5", "2.0")),
                LockPluginVersionsMojo.conflictingVersions(List.of(
                        new DefaultArtifact("g:a:1.5"),
                        new DefaultArtifact("g:a:2.0"),
                        new DefaultArtifact("g:b:1.0"),
                        new DefaultArtifact("g:b:1.0"))));
    }
}
