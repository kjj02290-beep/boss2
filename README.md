# Cataclysm Boss Enhancement

Minecraft 1.20.1 / Forge 47.4.29 / Cataclysm 3.31

All enhancements apply only to Cataclysm bosses carrying the entity scoreboard tag `CataclysmEnhanced` (or the matching persistent-data flag).

```mcfunction
/summon cataclysm:scylla ~ ~ ~ {Tags:["CataclysmEnhanced"]}
/summon cataclysm:maledictus ~ ~ ~ {Tags:["CataclysmEnhanced"]}
/summon cataclysm:netherite_monstrosity ~ ~ ~ {Tags:["CataclysmEnhanced"]}
/summon cataclysm:ignis ~ ~ ~ {Tags:["CataclysmEnhanced"]}
```

Implemented enhancements:

- Scylla: three-anchor fan, random water/lightning spear companions, one vanilla lightning strike per nearby player during Wrath of the Storm, three consecutive leaps locked to the original target, and a 20-spear radial water volley between the two lightning slam impacts.
- Maledictus: phantom halberd lines extending 1–10 blocks with 0.3-second near-to-far spacing on melee hit frames, three 4-arrow bow volleys 1.5 seconds apart for both ground and airborne bow attacks, sequential player grab attempts that stop on the first failed grab, 30% attack damage increase per rage stack, Phantom Halberd/Axe hits fixed to exactly 1.0 health point after armor mitigation, and a visible rotating crossed red aura at five stacks.
- Netherite Monstrosity: state-8 charge creates ten paired side flame jets from inside to outside; state-3 ground impact creates ten random flame jets within 15 blocks at 0.5-second intervals; state-9 replaces the native circular flame-jet eruption with eight straight flame lanes extending 20 blocks; at or below 50% health, flame jets target each player within 20 blocks every 15 seconds. These added flame-jet hits apply 10 seconds of fire. The existing 15-second crater field remains.
- Ignis: each supported melee hit frame launches a visible server-side slash wave that travels 15 blocks forward; phase 3 draws a prominent pair of flame wings.

Original Cataclysm animations, primary attacks, and original projectile behavior are otherwise retained. No blocks are destroyed by these additions.
