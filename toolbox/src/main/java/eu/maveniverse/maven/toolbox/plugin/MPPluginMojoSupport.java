/*
 * Copyright (c) 2023-2026 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.toolbox.plugin;

import static java.util.Objects.requireNonNull;

import eu.maveniverse.domtrip.maven.Coordinates;
import eu.maveniverse.domtrip.maven.PomEditor;
import eu.maveniverse.maven.toolbox.shared.ArtifactVersionSelector;
import eu.maveniverse.maven.toolbox.shared.ResolutionRoot;
import eu.maveniverse.maven.toolbox.shared.ToolboxCommando;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.apache.maven.model.Build;
import org.apache.maven.model.BuildBase;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Extension;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.InputLocationTracker;
import org.apache.maven.model.InputSource;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.Profile;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.resolution.ArtifactDescriptorException;
import org.eclipse.aether.resolution.VersionRangeResolutionException;
import org.eclipse.aether.version.InvalidVersionSpecificationException;
import org.eclipse.aether.version.Version;

/**
 * Support class for "project aware" Mojos dealing with plugins.
 */
public abstract class MPPluginMojoSupport extends MPMojoSupport {
    /**
     * The plugin key in the format {@code <groupId>:<artifactId>} to display tree for. If plugin is from "known"
     * groupId (as configured in settings.xml) it may be in format of {@code :<artifactId>} and this mojo will find it.
     * Finally, if plugin key is plain string like {@code "clean"}, this mojo will apply some heuristics to find it.
     */
    @Parameter(property = "pluginKey")
    private String pluginKey;

    protected <T extends InputLocationTracker> Predicate<T> definedInCurrentProject() {
        return definedInProject(mavenProject.getOriginalModel()); // "file" model, due possible placeholder substitution
    }

    protected <T extends InputLocationTracker> Predicate<T> definedInProject(Model model) {
        requireNonNull(model, "model");
        // "file" model: groupId/version may be inherited from parent; mirrors Maven ModelProblemUtils.toId(Model)
        String groupId = model.getGroupId();
        String version = model.getVersion();
        if (model.getParent() != null) {
            if (groupId == null) {
                groupId = model.getParent().getGroupId();
            }
            if (version == null) {
                version = model.getParent().getVersion();
            }
        }
        String modelId = groupId + ":" + model.getArtifactId() + ":" + version;
        return tracker -> {
            if (tracker != null) {
                InputLocation location = tracker.getLocation("");
                if (location != null) {
                    InputSource source = location.getSource();
                    return source != null && Objects.equals(source.getModelId(), modelId);
                }
            }
            return false;
        };
    }

    protected Function<Model, Build> projectBuildSelector() {
        return model -> {
            if (model != null) {
                return model.getBuild();
            }
            return null;
        };
    }

    protected Function<Model, BuildBase> projectBuildBaseSelector() {
        return model -> {
            if (model != null) {
                return model.getBuild();
            }
            return null;
        };
    }

    protected Function<Model, BuildBase> profileBuildBaseSelector(String profileId) {
        requireNonNull(profileId, "profileId");
        return model -> {
            if (model != null) {
                for (Profile profile : model.getProfiles()) {
                    if (profileId.equals(profile.getId())) {
                        return profile.getBuild();
                    }
                }
            }
            return null;
        };
    }

    protected Function<BuildBase, List<Plugin>> buildManagedPluginsExtractor() {
        return build -> {
            if (build != null && build.getPluginManagement() != null) {
                return build.getPluginManagement().getPlugins();
            }
            return null;
        };
    }

    protected Function<BuildBase, List<Plugin>> buildPluginsExtractor() {
        return build -> {
            if (build != null) {
                return build.getPlugins();
            }
            return null;
        };
    }

    protected Function<Build, List<Extension>> buildExtensionsExtractor() {
        return build -> {
            if (build != null) {
                return build.getExtensions();
            }
            return null;
        };
    }

    protected Function<Plugin, ResolutionRoot> pluginToResolutionRoot(ToolboxCommando toolboxCommando) {
        return plugin -> {
            if (plugin != null) {
                try {
                    ResolutionRoot root = toolboxCommando.loadGav(
                            plugin.getGroupId() + ":" + plugin.getArtifactId() + ":" + plugin.getVersion());
                    if (!plugin.getDependencies().isEmpty()) {
                        root = root.builder()
                                .withDependencies(toDependencies(plugin.getDependencies()))
                                .build();
                    }
                    return root;
                } catch (InvalidVersionSpecificationException
                        | VersionRangeResolutionException
                        | ArtifactDescriptorException e) {
                    throw new IllegalArgumentException(e);
                }
            }
            return null;
        };
    }

    protected Function<Extension, ResolutionRoot> extensionToResolutionRoot(ToolboxCommando toolboxCommando) {
        return extension -> {
            if (extension != null) {
                try {
                    return toolboxCommando.loadGav(
                            extension.getGroupId() + ":" + extension.getArtifactId() + ":" + extension.getVersion());
                } catch (InvalidVersionSpecificationException
                        | VersionRangeResolutionException
                        | ArtifactDescriptorException e) {
                    throw new IllegalArgumentException(e);
                }
            }
            return null;
        };
    }

    protected ResolutionRoot pluginAsResolutionRoot(ToolboxCommando toolboxCommando, boolean mandatoryPluginKey) {
        Plugin plugin = null;
        if (pluginKey == null || pluginKey.trim().isEmpty()) {
            if (mandatoryPluginKey) {
                throw new IllegalArgumentException("Parameter 'pluginKey' must be set");
            } else {
                return null;
            }
        }
        if (pluginKey.startsWith(":")) {
            for (String pluginGroup : mojoSettings.getPluginGroups()) {
                plugin = mavenProject.getPlugin(pluginGroup + pluginKey);
                if (plugin != null) {
                    break;
                }
            }
        } else {
            plugin = mavenProject.getPlugin(pluginKey);
            if (plugin == null) {
                for (Plugin p : mavenProject.getBuildPlugins()) {
                    if (p.getKey().contains(pluginKey)) {
                        plugin = p;
                        break;
                    }
                }
            }
        }
        if (plugin == null) {
            // TODO: maybe warn the user?
            // logger.warn(
            //        "Plugin matching '{}' not found in project {} (packaging={})",
            //        pluginKey,
            //        mavenProject.getId(),
            //        mavenProject.getPackaging());
            return null;
        }
        return pluginToResolutionRoot(toolboxCommando).apply(plugin);
    }

    protected List<ResolutionRoot> allProjectManagedPluginsAsResolutionRoots(ToolboxCommando toolboxCommando) {
        return allProjectManagedPluginsAsResolutionRoots(toolboxCommando, mavenProject);
    }

    protected List<ResolutionRoot> allProjectPluginsAsResolutionRoots(ToolboxCommando toolboxCommando) {
        return allProjectPluginsAsResolutionRoots(toolboxCommando, mavenProject);
    }

    protected List<ResolutionRoot> allProjectExtensionsAsResolutionRoots(ToolboxCommando toolboxCommando) {
        return allProjectExtensionsAsResolutionRoots(toolboxCommando, mavenProject);
    }

    protected List<ResolutionRoot> allProjectManagedPluginsAsResolutionRoots(
            ToolboxCommando toolboxCommando, MavenProject mavenProject) {
        return selectExtractResolutionRoots(
                projectBuildBaseSelector(),
                buildManagedPluginsExtractor(),
                definedInCurrentProject(),
                pluginToResolutionRoot(toolboxCommando),
                mavenProject);
    }

    protected List<ResolutionRoot> allProjectPluginsAsResolutionRoots(
            ToolboxCommando toolboxCommando, MavenProject mavenProject) {
        return selectExtractResolutionRoots(
                projectBuildBaseSelector(),
                buildPluginsExtractor(),
                definedInCurrentProject(),
                pluginToResolutionRoot(toolboxCommando),
                mavenProject);
    }

    protected List<ResolutionRoot> allProjectExtensionsAsResolutionRoots(
            ToolboxCommando toolboxCommando, MavenProject mavenProject) {
        return selectExtractResolutionRoots(
                projectBuildSelector(),
                buildExtensionsExtractor(),
                definedInCurrentProject(),
                extensionToResolutionRoot(toolboxCommando),
                mavenProject);
    }

    protected List<ResolutionRoot> allManagedPluginsAsResolutionRoots(
            ToolboxCommando toolboxCommando, MavenProject mavenProject) {
        return selectExtractResolutionRoots(
                projectBuildBaseSelector(),
                buildManagedPluginsExtractor(),
                p -> true,
                pluginToResolutionRoot(toolboxCommando),
                mavenProject);
    }

    protected List<ResolutionRoot> allPluginsAsResolutionRoots(
            ToolboxCommando toolboxCommando, MavenProject mavenProject) {
        return selectExtractResolutionRoots(
                projectBuildBaseSelector(),
                buildPluginsExtractor(),
                p -> true,
                pluginToResolutionRoot(toolboxCommando),
                mavenProject);
    }

    protected List<ResolutionRoot> allExtensionsAsResolutionRoots(
            ToolboxCommando toolboxCommando, MavenProject mavenProject) {
        return selectExtractResolutionRoots(
                projectBuildSelector(),
                buildExtensionsExtractor(),
                p -> true,
                extensionToResolutionRoot(toolboxCommando),
                mavenProject);
    }

    protected List<ResolutionRoot> allProfileManagedPluginsAsResolutionRoots(
            ToolboxCommando toolboxCommando, String profileId) {
        return selectExtractResolutionRoots(
                profileBuildBaseSelector(profileId),
                buildManagedPluginsExtractor(),
                definedInCurrentProject(),
                pluginToResolutionRoot(toolboxCommando),
                mavenProject);
    }

    protected List<ResolutionRoot> allProfilePluginsAsResolutionRoots(
            ToolboxCommando toolboxCommando, String profileId) {
        return selectExtractResolutionRoots(
                profileBuildBaseSelector(profileId),
                buildPluginsExtractor(),
                definedInCurrentProject(),
                pluginToResolutionRoot(toolboxCommando),
                mavenProject);
    }

    /**
     * Collects plugins from the main build AND from all profile builds, keyed by scope.
     * The map key is {@code null} for the main {@code <build>} section, or a profile id string
     * for plugins declared inside {@code <profiles>/<profile>/<build>/<plugins>}.
     *
     * <p>Insertion order is preserved: main build first, then profiles in declaration order.</p>
     *
     * @param toolboxCommando the toolbox commando
     * @param profiles if {@code false}, only the effective main build is collected (no profile handling at all)
     * @return ordered map of scope → resolution roots (null key = main build)
     */
    protected Map<String, List<ResolutionRoot>> allProjectPluginsAsResolutionRootsPerScope(
            ToolboxCommando toolboxCommando, boolean profiles) {
        return perScope(toolboxCommando, buildPluginsExtractor(), profiles);
    }

    /**
     * Collects managed plugins from the main build AND from all profile builds, keyed by scope.
     *
     * @param toolboxCommando the toolbox commando
     * @param profiles if {@code false}, only the effective main build is collected (no profile handling at all)
     * @return ordered map of scope → resolution roots (null key = main build)
     */
    protected Map<String, List<ResolutionRoot>> allProjectManagedPluginsAsResolutionRootsPerScope(
            ToolboxCommando toolboxCommando, boolean profiles) {
        return perScope(toolboxCommando, buildManagedPluginsExtractor(), profiles);
    }

    /**
     * Returns the distinct artifacts of all scopes, for version lookup (scope matters only for write-back).
     */
    protected static List<Artifact> distinctArtifacts(Map<String, List<ResolutionRoot>> rootsPerScope) {
        return rootsPerScope.values().stream()
                .flatMap(List::stream)
                .map(ResolutionRoot::getArtifact)
                .distinct()
                .collect(Collectors.toList());
    }

    private Map<String, List<ResolutionRoot>> perScope(
            ToolboxCommando toolboxCommando, Function<BuildBase, List<Plugin>> extractor, boolean profiles) {
        Predicate<Plugin> definedInModel = definedInCurrentProject();
        Function<Plugin, ResolutionRoot> transformer = pluginToResolutionRoot(toolboxCommando);
        Map<String, List<ResolutionRoot>> result = new LinkedHashMap<>();
        if (!profiles) {
            List<ResolutionRoot> mainRoots = selectExtractResolutionRoots(
                    projectBuildBaseSelector(), extractor, definedInModel, transformer, mavenProject);
            if (!mainRoots.isEmpty()) {
                result.put(null, mainRoots);
            }
            return result;
        }

        // The effective main build has active profile plugins and property overrides merged in. A plugin whose
        // version comes from a profile must not be updated from that version in the main build: use the main
        // build's own declared version (from the raw model) instead, or drop it if main does not declare one.
        Model model = mavenProject.getModel();
        Set<String> profileVersionLocations = new HashSet<>();
        for (Profile profile : model.getProfiles()) {
            for (Function<BuildBase, List<Plugin>> e :
                    List.of(buildPluginsExtractor(), buildManagedPluginsExtractor())) {
                List<Plugin> plugins = e.apply(profile.getBuild());
                if (plugins != null) {
                    plugins.forEach(p -> profileVersionLocations.add(versionLocation(p)));
                }
            }
        }
        profileVersionLocations.remove(null);
        Model originalModel = mavenProject.getOriginalModel();
        List<Plugin> rawMainPlugins = extractor.apply(projectBuildBaseSelector().apply(originalModel));
        List<ResolutionRoot> mainRoots = new ArrayList<>();
        List<Plugin> mainPlugins = extractor.apply(projectBuildBaseSelector().apply(model));
        if (mainPlugins != null) {
            for (Plugin plugin : mainPlugins) {
                if (!definedInModel.test(plugin)) {
                    continue;
                }
                Plugin declared = mainDeclared(plugin, rawMainPlugins, originalModel);
                if (profileVersionLocations.contains(versionLocation(plugin))) {
                    if (declared == null) {
                        continue;
                    }
                    plugin = declared;
                } else if (declared != null && !declared.getVersion().equals(plugin.getVersion())) {
                    // version property overridden elsewhere (active profile, settings, user property)
                    plugin = declared;
                }
                mainRoots.add(transformer.apply(plugin));
            }
        }
        if (!mainRoots.isEmpty()) {
            result.put(null, mainRoots);
        }

        // Profile builds: skip plugins with no declared version (they inherit from <pluginManagement>).
        // Inactive profiles are not interpolated against their own properties, and may need repositories
        // that are not in effect, so plugins we cannot resolve are skipped with a warning instead of failing.
        for (Profile profile : model.getProfiles()) {
            List<ResolutionRoot> profileRoots = new ArrayList<>();
            List<Plugin> plugins = extractor.apply(profile.getBuild());
            if (plugins != null) {
                for (Plugin plugin : plugins) {
                    if (plugin.getVersion() == null || !definedInModel.test(plugin)) {
                        continue;
                    }
                    if (plugin.getVersion().contains("${")) {
                        getOutput()
                                .warn(
                                        "Skipping plugin {} in profile {}: version {} cannot be interpolated",
                                        plugin.getKey(),
                                        profile.getId(),
                                        plugin.getVersion());
                        continue;
                    }
                    try {
                        profileRoots.add(transformer.apply(plugin));
                    } catch (IllegalArgumentException e) {
                        getOutput()
                                .warn(
                                        "Skipping plugin {} in profile {}: {}",
                                        plugin.getKey(),
                                        profile.getId(),
                                        e.getMessage());
                    }
                }
            }
            if (!profileRoots.isEmpty()) {
                result.put(profile.getId(), profileRoots);
            }
        }
        return result;
    }

    /**
     * Returns a copy of the effective plugin carrying the version declared in the main build of the raw model, or
     * {@code null} if main does not declare a version (or declares one we cannot resolve from raw properties).
     */
    private static Plugin mainDeclared(Plugin effective, List<Plugin> rawMainPlugins, Model originalModel) {
        if (rawMainPlugins == null) {
            return null;
        }
        for (Plugin raw : rawMainPlugins) {
            if (effective.getKey().equals(raw.getKey()) && raw.getVersion() != null) {
                String version = raw.getVersion();
                if (version.startsWith("${") && version.endsWith("}")) {
                    // ponytail: only a plain ${prop} from this POM's properties, not nested/inherited expressions
                    version = originalModel.getProperties().getProperty(version.substring(2, version.length() - 1));
                }
                if (version == null || version.contains("${")) {
                    return null;
                }
                Plugin result = effective.clone();
                result.setVersion(version);
                return result;
            }
        }
        return null;
    }

    private static String versionLocation(Plugin plugin) {
        InputLocation location = plugin.getLocation("version");
        return location == null ? null : location.getLineNumber() + ":" + location.getColumnNumber();
    }

    private <T, B extends BuildBase, S> List<T> selectExtractResolutionRoots(
            Function<Model, B> selector,
            Function<B, List<S>> extractor,
            Predicate<S> predicate,
            Function<S, T> transformer,
            MavenProject mavenProject) {
        List<T> result = new ArrayList<>();
        List<S> subjects = extractor.apply(selector.apply(mavenProject.getModel()));
        if (subjects != null) {
            for (S subject : subjects) {
                if (!predicate.test(subject)) {
                    continue;
                }
                result.add(transformer.apply(subject));
            }
        }
        return result;
    }

    /**
     * Calculates plugin version updates per POM scope (main build or a profile).
     *
     * <p>For each scope, only the artifacts declared in that scope are considered, and their updates are
     * computed from the per-artifact version data that was already resolved. This prevents a same-GA plugin
     * declared in two different scopes (e.g. main build at 1.0 and a profile at 2.0) from having one
     * scope's target version written into the other.</p>
     *
     * @param toolboxCommando     the toolbox commando
     * @param allVersions         the resolved version map for all artifacts (across all scopes)
     * @param rootsPerScope       plugins grouped by scope (null key = main build, non-null = profile id)
     * @param artifactVersionSelector the version selector
     * @return ordered map of scope → updates, containing only scopes that have updates
     */
    protected Map<String, List<Artifact>> calculatePluginUpdatesPerScope(
            ToolboxCommando toolboxCommando,
            Map<Artifact, List<Version>> allVersions,
            Map<String, List<ResolutionRoot>> rootsPerScope,
            ArtifactVersionSelector artifactVersionSelector) {
        Map<String, List<Artifact>> result = new LinkedHashMap<>();
        for (Map.Entry<String, List<ResolutionRoot>> entry : rootsPerScope.entrySet()) {
            // Exact artifact identity (GAV), so a same-GA plugin at another version in another scope does not
            // contribute an update to this scope.
            Map<Artifact, List<Version>> scopeVersions = new HashMap<>();
            for (ResolutionRoot root : entry.getValue()) {
                List<Version> versions = allVersions.get(root.getArtifact());
                if (versions != null) {
                    scopeVersions.put(root.getArtifact(), versions);
                }
            }
            List<Artifact> scopeUpdates = toolboxCommando.calculateUpdates(scopeVersions, artifactVersionSelector);
            if (!scopeUpdates.isEmpty()) {
                result.put(entry.getKey(), scopeUpdates);
            }
        }
        return result;
    }

    /**
     * Applies updates calculated by {@link #calculatePluginUpdatesPerScope}, each into its own POM scope.
     *
     * @param subject the POM section to update ({@code PLUGINS} or {@code MANAGED_PLUGINS})
     */
    protected void applyPluginUpdatesPerScope(
            ToolboxCommando toolboxCommando,
            ToolboxCommando.EditSession editSession,
            Map<String, List<Artifact>> updatesPerScope,
            ToolboxCommando.PomOpSubject subject)
            throws Exception {
        for (Map.Entry<String, List<Artifact>> entry : updatesPerScope.entrySet()) {
            toolboxCommando.editPom(
                    editSession, subject, ToolboxCommando.Op.UPDATE, entry.getValue()::stream, entry.getKey());
        }
    }

    /**
     * A dependency declared on a (managed) plugin in the POM of current project.
     *
     * @param profileId  the profile declaring the plugin, or {@code null} for main build
     * @param managed    whether the plugin is declared in {@code pluginManagement}
     * @param plugin     the plugin, as in raw model
     * @param dependency the dependency, as in raw model
     * @param artifact   the dependency artifact, interpolated
     */
    protected record PluginDependency(
            String profileId, boolean managed, Plugin plugin, Dependency dependency, Artifact artifact) {}

    /**
     * Collects dependencies of plugins and managed plugins declared in the POM of current project. Works off the raw
     * model, as in effective model the dependencies of managed, inherited and profile plugins are merged.
     *
     * @param profiles whether to collect from profile builds as well
     */
    protected List<PluginDependency> projectPluginDependencies(boolean profiles) {
        Model model = mavenProject.getOriginalModel();
        List<PluginDependency> result = new ArrayList<>();
        collectPluginDependencies(result, null, model.getBuild(), model.getProperties());
        if (profiles) {
            for (Profile profile : model.getProfiles()) {
                Properties properties = new Properties();
                properties.putAll(model.getProperties());
                properties.putAll(profile.getProperties());
                collectPluginDependencies(result, profile.getId(), profile.getBuild(), properties);
            }
        }
        return result;
    }

    private void collectPluginDependencies(
            List<PluginDependency> result, String profileId, BuildBase build, Properties properties) {
        Function<String, String> interpolator = projectInterpolator();
        for (boolean managed : new boolean[] {true, false}) {
            List<Plugin> plugins = (managed ? buildManagedPluginsExtractor() : buildPluginsExtractor()).apply(build);
            if (plugins == null) {
                continue;
            }
            for (Plugin plugin : plugins) {
                for (Dependency dependency : plugin.getDependencies()) {
                    if (dependency.getVersion() == null) {
                        continue; // nothing to check or update
                    }
                    Dependency declared = dependency.clone();
                    // prefer the value declared in the same scope, as that is what gets updated
                    String property = propertyName(dependency.getVersion());
                    if (property != null) {
                        declared.setVersion(properties.getProperty(property, dependency.getVersion()));
                    }
                    String gav = interpolator.apply(mavenDependencyToGavString(declared));
                    if (gav.contains("${")) {
                        getOutput()
                                .warn(
                                        "Skipping dependency {} of plugin {}: cannot be interpolated",
                                        gav,
                                        plugin.getKey());
                        continue;
                    }
                    Artifact artifact = new DefaultArtifact(gav);
                    if (!isReactorProject(artifact)) {
                        result.add(new PluginDependency(profileId, managed, plugin, dependency, artifact));
                    }
                }
            }
        }
    }

    /**
     * Calculates POM edits that update plugin dependencies, each in the place it was declared.
     */
    protected List<Consumer<PomEditor>> pluginDependencyUpdates(
            ToolboxCommando toolboxCommando,
            Map<Artifact, List<Version>> allVersions,
            List<PluginDependency> pluginDependencies,
            ArtifactVersionSelector artifactVersionSelector) {
        List<Consumer<PomEditor>> result = new ArrayList<>();
        for (PluginDependency pluginDependency : pluginDependencies) {
            List<Version> versions = allVersions.get(pluginDependency.artifact());
            if (versions != null) {
                toolboxCommando
                        .calculateUpdates(Map.of(pluginDependency.artifact(), versions), artifactVersionSelector)
                        .forEach(a -> result.add(e -> updatePluginDependency(e, pluginDependency, a.getVersion())));
            }
        }
        return result;
    }

    private void updatePluginDependency(PomEditor editor, PluginDependency target, String version) {
        // DomTrip would replace the property reference with literal version
        String property = propertyName(target.dependency().getVersion());
        if (property != null) {
            if (target.profileId() != null) {
                var profileProperty = editor.profiles()
                        .findProfile(target.profileId())
                        .childElement("properties")
                        .flatMap(p -> p.childElement(property));
                if (profileProperty.isPresent()) {
                    profileProperty.orElseThrow().textContent(version);
                    return;
                }
            }
            if (!editor.properties().updateProperty(false, property, version)) {
                getOutput()
                        .warn(
                                "Skipping update of dependency {} of plugin {} to {}: property {} is not defined in this POM",
                                target.artifact(),
                                target.plugin().getKey(),
                                version,
                                property);
            }
            return;
        }
        PomEditor.Plugins plugins =
                target.profileId() == null ? editor.plugins() : editor.plugins().forProfile(target.profileId());
        Coordinates plugin =
                Coordinates.of(target.plugin().getGroupId(), target.plugin().getArtifactId(), null);
        PomEditor.Plugins.PluginDependencies dependencies = target.managed()
                ? plugins.managedPluginDependencies(false, plugin)
                : plugins.pluginDependencies(false, plugin);
        if (dependencies != null) {
            Dependency dependency = target.dependency();
            dependencies.updateDependency(
                    false,
                    Coordinates.of(
                            dependency.getGroupId(),
                            dependency.getArtifactId(),
                            version,
                            dependency.getClassifier(),
                            dependency.getType()));
        }
    }

    /**
     * Returns the property name if version is a plain <code>${property}</code> reference, {@code null} otherwise.
     */
    private static String propertyName(String version) {
        return version.startsWith("${") && version.indexOf('}') == version.length() - 1
                ? version.substring(2, version.length() - 1)
                : null;
    }
}
