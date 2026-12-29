/*
 * Copyright (c) 2023-2026 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.toolbox.plugin.hello;

import eu.maveniverse.domtrip.maven.PomEditor;
import eu.maveniverse.maven.toolbox.shared.Result;
import eu.maveniverse.maven.toolbox.shared.ToolboxCommando;
import java.util.List;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import picocli.CommandLine;

/**
 * Sets POM property, adds it if not present. Edits only the root POM, properties of profiles are not considered.
 */
@CommandLine.Command(name = "set-property", description = "Sets POM property, adds it if not present")
@Mojo(name = "set-property", requiresProject = false, threadSafe = true)
public class SetProperty extends HelloProjectMojoSupport {
    /**
     * The property name.
     */
    @CommandLine.Parameters(index = "0", description = "The property name", arity = "1")
    @Parameter(property = "name", required = true)
    private String name;

    /**
     * The property value.
     */
    @CommandLine.Parameters(index = "1", description = "The property value", arity = "1")
    @Parameter(property = "value", required = true)
    private String value;

    /**
     * Leave the property alone if already present in the POM. Properties inherited from parent are not considered.
     */
    @CommandLine.Option(
            names = {"--onlyIfMissing"},
            description = "Leave the property alone if already present in the POM")
    @Parameter(property = "onlyIfMissing")
    private boolean onlyIfMissing;

    @Override
    protected Result<Boolean> doExecute() throws Exception {
        if (dryRun) {
            getOutput().tell("Dry run: not setting property {}", name);
            return Result.success(Boolean.TRUE);
        }
        try (ToolboxCommando.EditSession editSession = getToolboxCommando().createEditSession(getRootPom())) {
            getToolboxCommando().editPom(editSession, List.of(s -> {
                if (!onlyIfMissing || !hasProperty(s)) {
                    s.properties().updateProperty(true, name, value);
                }
            }));
        }
        return Result.success(Boolean.TRUE);
    }

    private boolean hasProperty(PomEditor editor) {
        return editor.root()
                .childElement("properties")
                .flatMap(p -> p.childElement(name))
                .isPresent();
    }
}
