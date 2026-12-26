# Cataclysm Boss Enhancement

Minecraft 1.20.1 / Forge 47.4.29 mod for L_Ender's Cataclysm 3.31.

## Compatibility
- Minecraft: 1.20.1
- Forge: 47.4.29
- L_Ender's Cataclysm: 3.31
- Java: 17

## Enable only for tagged Netherite Monstrosity
The mod only affects a Netherite Monstrosity carrying the standard entity scoreboard tag `CataclysmEnhanced`.

```mcfunction
/summon cataclysm:netherite_monstrosity ~ ~1 ~ {Tags:["CataclysmEnhanced"]}
```

Ordinary Netherite Monstrosities are ignored.

## Existing attack enhancements

The implementation observes Cataclysm's existing attack state and attack tick. It does not replace the original boss AI or force a new attack animation.

- Slam (state 3): after the original impact, a cross-shaped Flame Jet wave expands outward, followed by a diagonal wave.
- Shoulder charge (state 8): leaves fixed Flame Jet pillars along the charge route in a symmetric row.
- Ground stomp (state 9): selects five fixed locations and repeatedly creates Flame Jets there for 15 seconds.
- Flare shot (state 10): a direct hit from the existing Flare Bomb applies Cataclysm's Blazing Brand effect.
- Lava absorption (state 7): at the absorption pulse, grants Resistance III and a blue aura for 30 seconds.
- Lava spit (state 6): when an existing Lava Bomb has placed its lava, an attackable red crystal target is placed above it. The target has 200 HP; destroying it removes its linked lava. Remaining targets and lava are removed when the tagged boss dies or leaves the level.

The crystal uses a hidden vanilla Armor Stand as its hitbox and a Cataclysm lava-power-cell item as its visible head item, so the feature does not register a new entity type or require a custom renderer.

## Build
GitHub Actions builds with Java 17 and Gradle 8.8. The output JAR is published as a workflow artifact.
