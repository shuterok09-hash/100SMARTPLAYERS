# 100 SMART PLAYERS

A NeoForge mod for Minecraft 26.4 that aims to make a single-player world feel like a survival multiplayer server populated by autonomous AI players.

## Target
- Minecraft Java Edition 26.4
- NeoForge 26.4.x
- Java 25

## Design
- 100 NPCs spawned at independently randomized positions within a 1000x1000 world area.
- Randomly formed groups, with some NPCs remaining solo.
- Server-like survival behaviour, simple relations, clans, PvP and an auction house.
- Persistent off-screen simulation for NPCs in unloaded chunks.
- Optional Xaero map integration on clients that have a supported Xaero build.

## Build
Use JDK 25 and Gradle 9.2.1:
```bash
gradle build
```
The GitHub Actions workflow builds the mod and uploads the JAR as an artifact.

## Status
Development is in progress. Features are added behind explicit implementation and CI verification; do not treat an unverified build as a release.
