# Cataclysm Boss Enhancement

Fresh Forge project for Minecraft 1.20.1 / Forge 47.4.29.

## Compatibility
- Minecraft: 1.20.1
- Forge: 47.4.29
- L_Ender's Cataclysm: 3.31
- Lionfish API: 3.0+

## Tagged boss detection
Only a Netherite Monstrosity carrying the entity scoreboard tag `CataclysmEnhanced` is recognized by this mod. Ordinary Netherite Monstrosities are ignored.

Use this summon command:

```mcfunction
/summon cataclysm:netherite_monstrosity ~ ~1 ~ {Tags:["CataclysmEnhanced"]}
```

The previous custom root NBT field `{CataclysmEnhanced:1b}` is not the tag mechanism used by this version. The standard entity `Tags` list is used instead.

Recognition is currently logged on the server. This build does not yet add boss attacks or combat behavior.

## Project approach
This repository is a clean implementation. The previous `boss` repository is a reference only and remains unchanged.

The implementation scope is limited to tag detection and non-combat visuals, particle/aura presentation, and animation playback/transition/cleanup where these can be isolated safely. Combat attacks, damage, projectiles, movement, stun, and cooldown behavior are not part of this implementation.

## Build
The GitHub Actions workflow builds with Java 17 and Gradle 8.8.
