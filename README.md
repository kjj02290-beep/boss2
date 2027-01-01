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

- Scylla: phase 2 onward adds a sparse, symmetrical mint wing silhouette made from server-side particles.
- Maledictus: phantom halberd lines extending 1–10 blocks with 0.3-second near-to-far spacing on melee hit frames, three 4-arrow bow volleys 1.5 seconds apart for both ground and airborne bow attacks, sequential player grab attempts that stop on the first failed grab, 30% attack damage increase per rage stack, Phantom Halberd/Axe hits fixed to exactly 1.0 health point after armor mitigation, and a visible rotating crossed red aura at five stacks. At five rage stacks, hits apply cataclysm:abyssal_curse for 5 seconds, starting at level 1 and stacking to level 5. Mass Effect gains an expanding 30-block ring that deals 5 hearts of fixed damage as it reaches players; the existing 5% maximum-health heal at full rage remains.
- Netherite Monstrosity: the sustained crater and ground-pillar patterns each use five pillars in a plus shape and remain for 40 seconds. State-8 charge creates paired side flame jets from inside to outside, one pillar per side, 0.1 seconds between pairs and 0.3 seconds between waves; already-started waves finish after the charge ends. State-9 keeps its eight straight flame lanes extending 20 blocks. Added flame-jet hits apply 10 seconds of fire.
- Ignis: each supported melee hit frame launches a visible server-side slash wave that travels 15 blocks forward; phase 3 draws a sparse pair of blue wings made from server-side particles.

Original Cataclysm animations, primary attacks, and original projectile behavior are otherwise retained. No blocks are destroyed by these additions.


Latest wing and flame adjustments:
- Ignis: preserve the original phase-three wing outline and add two shorter, lower-angle copies beneath it; brighten the blue wing and slash particles.
- Scylla: preserve the current wing outline and add a straight center rib to form a connected triangular three-branch silhouette. Thundercloud adds one 64-lightning-spear burst (8 directions × 8 close-spread spears), slightly downward, while suppressing the native repeated spear stream during that attack.
- Netherite Monstrosity: the slam shockwave expands through five rings at 5, 10, 15, 20 and 25 blocks in radius; flame-pillar particles and charge jets are lifted to ground level, the five-pillar plus patterns touch directly, and each charge position creates a five-pillar plus. Fire-type damage within 30 blocks of an enhanced Netherite Monstrosity is normalized to exactly 1 health point.
