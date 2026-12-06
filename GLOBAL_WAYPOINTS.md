# Global Waypoints 26.2

## Installation

Use Java 25 and Minecraft 26.2 on both ends. The Fabric client needs Waypoint Mod, Fabric Loader 0.20.1 or later and Fabric API 0.161.1+26.2 or a compatible later 26.2 build.

- **Paper server**. Install GlobalWayPoint in the server's plugins directory and restart. Paper build 135 is the build used for testing.
- **Fabric server**. Install the same Waypoint Mod JAR and Fabric API in the server's mods directory.
- **Integrated server**. Optional. Add the JVM argument `-Dwaypointmod.integratedGlobal=true` to enable it. The default is disabled.
- Players without the client mod can use server commands if authorized. Players with the mod can keep using local waypoints on a server with no backend.

Server data lives in `plugins/GlobalWayPoint/waypoints.json` on Paper and `<world>/globalwaypoints/waypoints.json` on Fabric. The repository retains the previous valid version in `waypoints.json.bak`. Startup and reload recover from that backup when possible. Keep both files when moving a server. Keep their UUID separate when cloning a server into a distinct instance. For a transfer between backends, keep the same UUID only if they represent the same logical server and review the world keys before importing. Client-side hiding and favorites live in `config/global-waypoint-preferences.json`, keyed by server UUID and point UUID.

Paper uses the actual Bukkit world key, including for worlds with the same dimension type. Fabric uses the dimension registry key. The server sends exact world context separately from each point. Only enabled points in the current authoritative world are rendered in the HUD, locator and world. Missing worlds stay in the JSON file and may be displayed in Global.

## Permissions

| Permission | Default |
| --- | --- |
| globalwaypoint.view | Everyone |
| globalwaypoint.create | OP |
| globalwaypoint.edit | OP, own records |
| globalwaypoint.delete | OP, own records |
| globalwaypoint.manage | OP, all records |
| globalwaypoint.reload | OP |

Paper uses Bukkit permission checks, including permission manager overrides. Fabric uses Fabric Permissions API nodes `globalwaypoint:view`, `globalwaypoint:create`, etc. A provider's explicit false wins over the default. Management is an independent privilege permitting creation and changes to other authors' records. Deny management as well when removing an administrator's access to individual operations. View is required for every player mutation, even with management. Restricted records are delivered only to their author or a viewer with management. Console has a reserved nil UUID and, by default, full access. Permissions are refreshed every ten server ticks and checked again when a mutation reaches the write queue.

## Player controls

Open **Global** in the regular waypoint screen. The server status is visible at the top. Each row shows a server indicator, position and world. The information button shows full details. Your hide and favorite controls are personal. Authorized users can add, edit and delete. Switch Local/Global at the top of a new waypoint editor. Use **Make Global** in a saved local waypoint's editor to publish that saved point. A separate dialog offers to remove the original only after the backend confirms persistence. When another editor changes a point, **Use latest revision** lets you explicitly rebase your draft on the current record; review your proposal before saving.

## Commands

| Command | Result |
| --- | --- |
| `/gwp add "Central Market"` | Add at the player's position |
| `/gwp add "Central Market" 128 70 310` | Add in the player's current world |
| `/gwp add "Central Market" minecraft:overworld 128 70 310` | Console syntax |
| `/gwp info <name-or-uuid>` | Display visible details |
| `/gwp list` | List visible points, up to 50 entries plus a remaining count |
| `/gwp rename <name-or-uuid> "New Name"` | Rename |
| `/gwp move <name-or-uuid> <x> <y> <z>` | Move within the point's world |
| `/gwp color <name-or-uuid> #E5B966` | Change RGB |
| `/gwp remove <name-or-uuid>` | Delete |
| `/gwp reload` | Reload persistent data and resynchronize |
| `/wp publish "Local Name"` | Publish an existing local point from the Fabric client |

Use double quotes around names with spaces. Server commands support escaped quotes and backslashes inside quoted names. Both command adapters use the same parser. UUIDs are unambiguous and are always suggested for accessible records. Paper replaces only the current tab-completion argument, so use UUID completion for a multiword name you've already started typing. Console can move an existing point using its stored world.

## Trusted server API

Use `org.lmnx.gwp.GlobalWaypointService` from the backend JAR as a compile-only dependency. A Paper integration should declare a dependency on GlobalWayPoint and resolve the service through `Bukkit.getServicesManager().load(GlobalWaypointService.class)`. Fabric integrations should obtain it with `FabricGlobalWaypoints.service(minecraftServer)` from the server thread. An empty lookup means the backend is disabled or not running.

```java
var draft = new Wire.Draft("Central Market", "minecraft:overworld", 128, 70, 310,
        0xE5B966, "default", "Central trading area", Wire.Visibility.PUBLIC, true);
Runnable unsubscribe = service.subscribe(change -> logger.info(change.operation().name()));
service.mutate(GlobalWaypointService.Operation.CREATE, null, 0, draft, null)
        .thenAccept(result -> {
            if (result.ok()) logger.info(result.point().id().toString());
            else logger.warning(result.error());
        });
// Call unsubscribe.run() on plugin/mod teardown.
// For UPDATE and DELETE pass the point's UUID and its last known revision.
```

This is a trusted API. Use it for server automation and enforce application permissions before acting on behalf of a user. Call mutating methods and subscribe/unsubscribe on the game thread. Completion callbacks for accepted work and committed change listeners also run there. Don't block the game thread waiting for completion. Collections and records returned to consumers are immutable.

## Build and verification

The Fabric repository owns `global-core/`, a platform-independent Java source module. Both Gradle builds compile exactly that directory into their JARs, including running the same tests and byte vectors. With the provided Desktop layout the Paper project finds it using a relative default. For another checkout layout pass `-PwaypointCoreDir=<path-relative-to-Paper-project>`. No common JAR needs to be copied or published separately.

Run `gradlew.bat build` in each project using Java 25. For the shared suite alone run `gradlew.bat testGlobalWaypoints` in either project. Run `gradlew.bat runClientGameTest` in Fabric for the existing client regression tests. To include real servers, start independently configured local 26.2 instances with the built artifacts and an operator client profile named Player0, then set `GWP_TEST_PORTS=25591,25592,25593/unsupported` before invoking the test. The ports correspond to Paper with plugin, Fabric with mod, and a server without a backend. Use `/viewer` suffix for a backend that should grant view and deny create. Integration environments should use disposable worlds and a loopback bind.

Add `/revoke` to revoke the test operator while its Global editor is open. Add a trailing `/world` to exercise a dimension round trip. Set `GWP_TEST_CONSOLE=true` to have the test print `GWP_CONSOLE <port> <command>` for teleport and deop. Execute each printed command in the indicated server console while the test waits. On Paper use `minecraft:execute` and `minecraft:teleport` for dimension transfers. Restore operator status before another administrator run. Add a second `/unsupported` endpoint for Paper without the plugin.
