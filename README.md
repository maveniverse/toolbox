# Toolbox

Toolbox is a multi-faceted (CLI and Maven Plugin) utility that contains useful commands and also showcase usage
of [Maveniverse MIMA](https://github.com/maveniverse/mima).

## About the project

The Toolbox project started with manifold aims:
* replace `MIMA CLI`, provide drop-in replacement, but also continue improving it.
* provide alternative for `maven-dependency-plugin`, offering similar (sub)set of Mojos
* showcase MIMA, demonstrate how it helps to write reusable Resolver code that runs embedded in Maven (as Mojos or Extensions), but also outside of Maven as CLI
* to experiment: was birthplace of Resolver 2.x `ScopeManager` (that is now part of Resolver 2.x, while Toolbox up to 0.16.2 carried circumvention for Resolver 1.x and Maven 3.6+), fixing MNG-8041

## Usage

Usage: Use the `help` command/mojo to get help about Toolbox:

```
$ mvn eu.maveniverse.maven.plugins:toolbox:help -Ddetail
```

Use the `goal` property to display details for a specific command:

```
$ mvn eu.maveniverse.maven.plugins:toolbox:help -Ddetail=true -Dgoal=gav-classpath
```

or, instead of `mvn` use [JBang](https://www.jbang.dev):

```
$ jbang toolbox@maveniverse --help
```

or you can download the CLI JAR from Maven Central and run it directly.
Finally, just go over sources to get the idea what is happening.

To not have to type groupId of the plugin in Maven, just "toolbox", add
following snippet to your `settings.xml`:

```xml
  <pluginGroups>
    <pluginGroup>eu.maveniverse.maven.plugins</pluginGroup>
  </pluginGroups>
```

To use mvnsh extension, add this to your `extensions.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<extensions>
    <extension>
        <groupId>eu.maveniverse.maven.toolbox</groupId>
        <artifactId>mvnsh</artifactId>
        <version>0.7.1</version>
    </extension>
</extensions>
```

### Version cooldown

The goals that look for newer versions accept an optional `cooldown` (ISO-8601 duration), to ignore versions that were
published too recently:

```
$ mvn eu.maveniverse.maven.plugins:toolbox:versions -Dcooldown=P7D
$ jbang toolbox@maveniverse versions --cooldown P7D com.fasterxml.jackson.core:jackson-databind:2.18.0
```

Versions with unknown publish date are not ignored. Cooldown needs remote access, so it fails when used offline.

## MCP Usage

This setup example below require [JBang](https://www.jbang.dev/) on path.

Add it to MCP client (ie Claude Desktop uses `$HOME/.config/Claude/claude_desktop_config.json`):
```json
    "mcpServers": {
        "toolbox": {
            "command": "jbang",
            "args": ["--quiet",
                    "eu.maveniverse.maven.toolbox:mcp:$CURRENT_VERSION:runner"]
        }
    }
```

Note: **$CURRENT_VERSION** should be latest release.

## Requirements

Runtime requirement:
* Java 17+ (CLI and Maven Plugin)
* Maven 3.10.0+ (Maven Plugin); the last version supporting older Maven is 0.16.2

Build requirements:
* Java 21
* Maven 3.9.11+

## Project structure

Structure of the project:
* Subproject "shared" is a **reusable library** module, that depends on MIMA `Context` and Resolver APIs, and implements all the logic.
* Subproject "toolbox" is a Maven Plugin and a CLI at the same time, that exposes Toolbox operations as Mojos and commands. Each Mojo comes in two
  "flavors": without prefix (i.e. "tree"), that requires project, and uses `MavenProject` to get the data for requests, and "gav-" 
  prefixed ones (i.e. "gav-tree"), that do not require project, and is able to target any existing Artifact out there.
* Subproject "mvnsh" is a Maven 4 mvnsh extension, providing Toolbox as mvnsh commands.
