# Websocket Server for Minecraft (Bedrock Edition)

## Build

Gradle multi-module Kotlin/JVM project (Kotlin 2.4.21, JVM target 8).

Project layout:

```text
PEWSServer/
├── PEWSServer/                      single module
│   ├── build.gradle.kts
│   └── src/
│       ├── main/kotlin/com/xero/mcpews/       protocol core (Lite)
│       └── extended/kotlin/com/xero/mcpews/   events and commands (Extended)
├── demo/                            runnable Main demo
│   ├── build.gradle.kts
│   └── src/main/kotlin/Main.kt
├── gradle/                          wrapper + libs.versions.toml
├── build.gradle.kts                 shared JVM 8 / Kotlin / distribution config
├── settings.gradle.kts
├── gradle.properties
├── .editorconfig
└── README.md
```

Kotlin sources live under `src/main/kotlin` and keep the `com.xero.mcpews.*` package layout. The JVM API (including the `TYPE` fields) remains usable from Java; Kotlin properties expose the same JSON field names via `@SerializedName` where the property names differ.

```bash
./gradlew build
./gradlew dist                       # fat jars: Lite and Extended
./gradlew distLite                   # fat jar: only PEWSServerLite-fat.jar
./gradlew distExtended               # fat jar: only PEWSServer-fat.jar
./gradlew dist -Ppews.target=lite    # only Lite
./gradlew dist -Ppews.target=extended # only Extended
./gradlew dist -Ppews.target=both    # default: both
```

Outputs (all under `PEWSServer/build/libs/`):

```text
PEWSServerLite-fat.jar      # Lite + dependencies (fat)
PEWSServer-fat.jar          # Extended + Lite + dependencies (fat)
pewsserver-lite-thin.jar    # Lite thin jar
pewsserver-extended-thin.jar # Extended + Lite thin jar (self-contained classes)
pewsserver-thin.jar         # Extended + Lite thin jar (default module jar)
```

Run the demo:

```bash
./gradlew :demo:run
```

Dependencies are managed by Gradle (`gradle/libs.versions.toml`); the old `libs/*.jar` files are no longer used.

## How to use
1. Import `PEWSServerLite-fat.jar` (or the thin `pewsserver-lite-thin.jar` plus Maven dependencies).

2. Define you listener factory, this factory creates a listener for every WebSocket connection.
```java
class MyFactory extends MCListenerFactory {
    @Override
    public MCListener create(WebSocket conn) {
        return new MyListener();
    }
}

class MyListener implements MCListener {
    @Override
    public void onCreate(MCClient client) {
        //when finishing connecting
    }

    @Override
    public void onDestroy(MCClient client) {
        //when disconnecting
    }

    @Override
    public void onError(MCClient client, MCError error) {
        //when some error occurs in Minecraft Client
    }
}
```

3. Create a WebSocket server:
```java
WSServer server = new WSServer(new InetSocketAddress(19131), new MyFactory());
```

4. Run your server:
```java
server.start();
```

5. Now you can connect to this server by using command '/connect your_ip:port' on your client.


## How to listen to custom Event

1. Extend `com.xero.mcpews.event.Event`.

2. Add a public static field to store the `EventType` of this custom `Event` like this
and override method `getType()`, making it return the `EventType` field before.
```java 
public static final EventType TYPE = EventType.registerEventType("CustomEvent", CustomEvent.class);

@Override
public EventType getType() {
    return TYPE;
}
```

3. If you do not want to use Gson to serialize this type of event, you should add a public static
method with the following name and signature:
```java
public static CustomEvent fromJson(JsonElement json, Gson gson) {...}
```
otherwise, WSServer will use {@code gson.fromJson} to serialize it when receiving event with the specific name.
In Kotlin, declare that method in a companion object with `@JvmStatic` (for example `@JvmStatic fun fromJson(json: JsonElement, gson: Gson): CustomEvent`), and override `val type: EventType get() = TYPE`.

4. Finally, you can use `registerReceiver(CustomEvent.TYPE, myReceiver)` to subscribe the custom event.


## Thanks
- [jocopa3/PEWS-API](https://github.com/jocopa3/PEWS-API)
- [LNSSPsd/MyAgent](https://github.com/LNSSPsd/MyAgent)

## Android / R8

PEWSServer's `Frame`/`EventBody` resolve `fromJson` reflectively and Gson relies on field names. When consuming the jar with R8 enabled, keep the package:

```proguard
-keep class com.xero.mcpews.** { *; }
-keepclassmembers class com.xero.mcpews.** { *; }
```

## Migrated from PEWS-API

- `wsencrypt` handshake (`com.microsoft.minecraft.wsencrypt`), alongside plain WebSocket
- `CloseWebSocketCommand`, `ListCommand`, `ListDetailCommand`, `TimeSetCommand`, `TimeAddCommand`, `TimeQueryCommand`, `SetBlockCommand`, `SummonCommand`, `TestForBlockCommand`, `ExecuteCommand`
- `ChatFormatCode` utility
- Non-reflective `CommandParser` for `/setblock`, `/summon`, `/testforblock`, `/execute`, `/time ...`, `/list`, `/listd`, `/closewebsocket`, `/say`, `/fill`, `/enchant`, `/agent`
- `DebugListener` (adapted to PEWSServer per-connection `MCListener`)
- Legacy data enums in `com.xero.mcpews.mcenum`: `BlockType`, `EntityType`, `ItemType`, `DimensionType`, `EnchantType`, `FeatureType`, `GameModeType`, `GameRuleType` (Bedrock ~1.0.4 data; string block/entity names are recommended for newer versions)

MyAgent's agent command support is already covered by `AgentCommand` / `AgentCommandEvent`; its chat loops, fast enchant and controller commands are application behavior and remain outside the library.

## Request timeout

`MCClient` tracks pending commands and drops sessions that receive no response after
`requestTimeout` milliseconds (default 60000). Configure with `requestTimeout`,
`setRequestTimeoutTime(millis)` / `getRequestTimeoutTime()`, and inspect
`pendingCommandCount`. Attach a per-command callback with `Command.onTimeout(MCCommandTimeoutListener)`
(also exposed as `timeoutListener`). Timeouts are cancelled on response and on connection close.

`MCClient` also exposes PEWS-API-style connection helpers: `getSocket()`,
`unsubscribeFromAll()`, `closeServerSide()`, `closeClientSide()` and `close()`.
