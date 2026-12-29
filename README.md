# Cataclysm Boss Enhancement

Minecraft 1.20.1 / Forge 47.4.29 / Cataclysm 3.31

All enhancements apply only to Cataclysm bosses carrying the entity scoreboard tag `CataclysmEnhanced`.

```mcfunction
/summon cataclysm:scylla ~ ~ ~ {Tags:["CataclysmEnhanced"]}
/summon cataclysm:maledictus ~ ~ ~ {Tags:["CataclysmEnhanced"]}\n/summon cataclysm:netherite_monstrosity ~ ~ ~ {Tags:["CataclysmEnhanced"]}
```

Implemented enhancements:
- Scylla: three-anchor fan, random water/lightning spear companions, one vanilla lightning strike per nearby player during Wrath of the Storm, three consecutive leaps locked to the original target, and a 20-spear radial water volley between the two lightning slam impacts.
- Maledictus: phantom halberd lines extending 1–10 blocks with 0.3-second near-to-far spacing on melee hit frames, three 4-arrow bow volleys 1.5 seconds apart for both ground and airborne bow attacks, sequential player grab attempts that stop on the first failed grab, 30% attack damage increase per rage stack, and a rotating crossed red aura at five stacks.\n- Netherite Monstrosity: the state-3 fissure and shockwave hits set players on fire for 15 seconds; the state-9 crater field remains for 15 seconds and sets players on fire for 3 seconds on contact; the state-8 charge adds paired Cataclysm flame jets to both sides, with 5 seconds of fire on a successful hit.

Ignis is intentionally excluded. Original Cataclysm animations, primary attacks, and original projectile behavior are retained; this mod adds the requested extra actions around their server-side attack states.