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

- Scylla: phase 2 onward draws a symmetric three-bone `∧` wing skeleton in cyan particles, with no wing membrane or feather fill.
- Maledictus: phantom halberd lines extending 1–10 blocks with 0.3-second near-to-far spacing on melee hit frames, three 4-arrow bow volleys 1.5 seconds apart for both ground and airborne bow attacks, sequential player grab attempts that stop on the first failed grab, 30% attack damage increase per rage stack, Phantom Halberd/Axe hits fixed to exactly 1.0 health point after armor mitigation, and a visible rotating crossed red aura at five stacks. At five rage stacks, hits apply cataclysm:abyssal_curse for 5 seconds, starting at level 1 and stacking to level 5. Mass Effect gains an expanding 30-block ring that deals 5 hearts of fixed damage as it reaches players; the existing 5% maximum-health heal at full rage remains.
- Netherite Monstrosity: the sustained crater and ground-pillar patterns each use five pillars in a plus shape and remain for 40 seconds. State-8 charge creates one pillar per side, 0.1 seconds between pairs and 0.3 seconds between waves; all queued charge pillars stop immediately when the charge ends. State-9 uses eight straight flame lanes extending up to 10 blocks. The separate radial fire wave is also capped at a 10-block radius. Added flame-jet hits apply 10 seconds of fire.
- Ignis: each supported melee hit frame launches a visible server-side slash wave that travels 15 blocks forward; a symmetric three-bone wing skeleton uses red in phase 1 and sky-blue/cyan in phases 2–3, with phase 3 brighter. Aerial reinforced-smash circles are created on landing in a reduced pattern with 4-block spacing.

Original Cataclysm animations, primary attacks, and original projectile behavior are otherwise retained. No blocks are destroyed by these additions.


Latest wing and flame adjustments:
- Ignis: wing bones are rendered as three symmetric curved branches per side, with no membrane or feather fill. Ignis attack and wing colors follow the actual phase colors; visual particle output is reduced to approximately 80% while hit detection remains unchanged.
- Scylla: wing bones are rendered as three symmetric, mostly straight branches per side, with no membrane or feather fill. Thundercloud adds one 64-lightning-spear burst (8 directions × 8 close-spread spears), slightly downward, while suppressing the native repeated spear stream during that attack. Wing particle output is reduced to approximately 80%.
- Netherite Monstrosity: the slam shockwave expands through five rings at 5, 10, 15, 20 and 25 blocks in radius; flame-pillar particles and charge jets are lifted to ground level, and the five-pillar plus pattern remains compact. Fire-type damage within 30 blocks of an enhanced Netherite Monstrosity is normalized to exactly 1 health point.
