# Cataclysm Boss Enhancement

Fresh Forge project for Minecraft 1.20.1 / Forge 47.4.29.

## Compatibility
- Minecraft: 1.20.1
- Forge: 47.4.29
- L_Ender's Cataclysm: 3.31
- Lionfish API: 3.0+

## Project approach
This repository is a clean implementation. The previous `boss` repository is a reference only and remains unchanged.

The initial implementation scope is limited to non-combat visuals, particle/aura presentation, and animation playback/transition/cleanup where these can be isolated safely. Combat attacks, damage, projectiles, movement, stun, and cooldown behavior are not part of this implementation.

## Build
The GitHub Actions workflow builds with Java 17 and Gradle 8.8.
