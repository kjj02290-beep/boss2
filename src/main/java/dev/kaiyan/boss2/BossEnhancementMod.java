package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;
import org.slf4j.Logger;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Mod(BossEnhancementMod.MOD_ID)
public final class BossEnhancementMod {
    public static final String MOD_ID = "boss2";
    public static final String ENHANCED_TAG = "CataclysmEnhanced";

    private static final String SCYLLA_ID = "cataclysm:scylla";
    private static final String MALEDICTUS_ID = "cataclysm:maledictus";
    private static final String NETHERITE_MONSTROSITY_ID = "cataclysm:netherite_monstrosity";

    private static final String SCYLLA_WATER_SPEAR =
            "com.github.L_Ender.cataclysm.entity.projectile.Water_Spear_Entity";
    private static final String SCYLLA_LIGHTNING_SPEAR =
            "com.github.L_Ender.cataclysm.entity.projectile.Lightning_Spear_Entity";
    private static final Logger LOGGER = LogUtils.getLogger();
    // Cataclysm's Maledictus uses a green-teal tone for its native roar effects (26, 158, 130).
    private static final DustParticleOptions RAGE_DUST =
            new DustParticleOptions(new Vector3f(26.0F / 255.0F, 158.0F / 255.0F, 130.0F / 255.0F), 1.45F);

    private static final Map<String, Double> CONFIG_CACHE = new HashMap<>();
    private static final Set<String> REPORTED_REFLECTION_ERRORS = new HashSet<>();

    private static final Map<UUID, Deque<HalberdLine>> HALBERD_LINES = new HashMap<>();
    private static final Map<UUID, String> LAST_MELEE_TRIGGER = new HashMap<>();
    private static final Map<UUID, Boolean> MALEDICTUS_FULL_STACK_ULTIMATE = new HashMap<>();
    private static final Set<UUID> MALEDICTUS_ULTIMATE_HEALED = new HashSet<>();
    private static final Map<UUID, Long> LAST_SCYLLA_FAN_TRIGGER = new HashMap<>();
    private static final Map<UUID, Deque<ScyllaLightningFan>> SCYLLA_FAN_QUEUES = new HashMap<>();
    private static final Map<UUID, GrabSequence> GRAB_SEQUENCES = new HashMap<>();

    public BossEnhancementMod() {
    }

    @Mod.EventBusSubscriber(modid = MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static final class Events {
        private Events() {
        }

        @SubscribeEvent
        public static void onLivingTick(LivingEvent.LivingTickEvent event) {
            LivingEntity entity = event.getEntity();
            if (!(entity.level() instanceof ServerLevel level) || !entity.isAlive()) {
                return;
            }

            if (isEnhanced(entity, MALEDICTUS_ID)) {
                runMaledictus(level, entity);
            } else if (isEnhanced(entity, SCYLLA_ID)) {
                runScylla(level, entity);
            } else if (isEnhanced(entity, NETHERITE_MONSTROSITY_ID)) {
                runNetheriteMonstrosity(level, entity);
            }
        }

        @SubscribeEvent
        public static void onLivingDamage(LivingDamageEvent event) {
            Entity attacker = event.getSource().getEntity();
            Entity direct = event.getSource().getDirectEntity();
            if (attacker instanceof Projectile projectile && projectile.getOwner() != null) {
                attacker = projectile.getOwner();
            }
            if (attacker == null && direct instanceof Projectile projectile) {
                attacker = projectile.getOwner();
            }
            if (!isEnhanced(attacker, MALEDICTUS_ID)
                    || !(attacker instanceof LivingEntity boss)
                    || getInt(invoke(boss, "getRageMeter"), 0) < 5) {
                return;
            }
            applyBlazingBrand(event.getEntity());
        }

        private static void applyBlazingBrand(LivingEntity target) {
            try {
                Class<?> modEffect = Class.forName("com.github.L_Ender.cataclysm.init.ModEffect");
                Field effectField = modEffect.getField("EFFECTBLAZING_BRAND");
                Object registryObject = effectField.get(null);
                Object effectValue = invoke(registryObject, "get");
                if (!(effectValue instanceof MobEffect effect)) {
                    return;
                }

                MobEffectInstance current = target.getEffect(effect);
                int amplifier = current == null ? 0 : Math.min(255, current.getAmplifier() + 1);
                target.addEffect(new MobEffectInstance(effect, 100, amplifier, false, true, true));
            } catch (Throwable throwable) {
                reportReflectionError("Apply Maledictus Blazing Brand", throwable);
            }
        }

        @SubscribeEvent
        public static void onLivingHurt(LivingHurtEvent event) {
            Entity attacker = event.getSource().getEntity();
            Entity direct = event.getSource().getDirectEntity();

            if (attacker instanceof Projectile projectile && projectile.getOwner() != null) {
                attacker = projectile.getOwner();
            }
            if (attacker == null && direct instanceof Projectile projectile) {
                attacker = projectile.getOwner();
            }
            if (!isEnhanced(attacker, MALEDICTUS_ID) || !(attacker instanceof LivingEntity boss)) {
                return;
            }

            // During the grab sequence, only the currently selected player may be hit.
            if (getInt(invoke(boss, "getAttackState"), -1) == 29) {
                GrabSequence sequence = GRAB_SEQUENCES.get(boss.getUUID());
                if (sequence != null && sequence.currentTarget != null) {
                    if (!event.getEntity().getUUID().equals(sequence.currentTarget)) {
                        event.setCanceled(true);
                        return;
                    }
                }
            }

            int stacks = Math.max(0, Math.min(5, getInt(invoke(boss, "getRageMeter"), 0)));
            if (stacks <= 0) {
                return;
            }

            // Normalize Cataclysm's native rage scaling to the requested 30% per stack.
            String directName = direct == null ? "" : direct.getClass().getSimpleName();
            double existingPerStack = directName.equals("Phantom_Halberd_Entity") ? 0.10D
                    : directName.equals("Phantom_Arrow_Entity") ? 0.05D : 0.20D;

            double existingMultiplier = 1.0D + existingPerStack * stacks;
            double requestedMultiplier = 1.0D + 0.30D * stacks;
            event.setAmount((float) (event.getAmount() * requestedMultiplier / existingMultiplier));
        }

        private static void runMaledictus(ServerLevel level, LivingEntity boss) {
            int state = getInt(invoke(boss, "getAttackState"), 0);
            int attackTick = getInt(readField(boss, "attackTicks"), 0);
            long gameTime = level.getGameTime();
            UUID bossId = boss.getUUID();

            int rageStacks = Math.max(0, Math.min(5, getInt(invoke(boss, "getRageMeter"), 0)));
            if (rageStacks >= 5 && boss.tickCount % 2 == 0) {
                drawRageAura(level, boss);
            }

            // State 7 is Cataclysm's existing Mass Effect ultimate. Latch the
            // full-stack condition when it begins because the native attack resets rage at tick 34.
            if (state == 7) {
                MALEDICTUS_FULL_STACK_ULTIMATE.putIfAbsent(bossId, rageStacks >= 5);
                if (attackTick == 34 && MALEDICTUS_FULL_STACK_ULTIMATE.getOrDefault(bossId, false)
                        && MALEDICTUS_ULTIMATE_HEALED.add(bossId)) {
                    // Full-stack Mass Effect restores 5% of maximum health.
                    boss.heal(boss.getMaxHealth() * 0.05F);
                }
            } else {
                // Cataclysm's native Mass Effect chance is 7% per rage stack (35% at 5).
                // Clear its 150-tick cooldown while idle at full rage so the native
                // probability is rolled repeatedly instead of only once per cooldown.
                if (rageStacks >= 5) {
                    setIntField(boss, "masseffect_cooldown", 0);
                }
                MALEDICTUS_FULL_STACK_ULTIMATE.remove(bossId);
                MALEDICTUS_ULTIMATE_HEALED.remove(bossId);
            }

            String meleeKey = (boss.tickCount - attackTick) + ":" + state + ":" + attackTick;
            if (isMaledictusMeleeFrame(state, attackTick)
                    && !meleeKey.equals(LAST_MELEE_TRIGGER.get(boss.getUUID()))) {
                LAST_MELEE_TRIGGER.put(boss.getUUID(), meleeKey);
                enqueueHalberdLine(boss, gameTime);
            }
            processHalberdLines(boss, gameTime);

            handleGrabSequence(level, boss, state, attackTick);
        }

        private static boolean isMaledictusMeleeFrame(int state, int tick) {
            return switch (state) {
                case 1 -> tick == 25;                         // ordinary swing
                case 9 -> tick == 4;                          // landing slam
                case 11, 12, 13, 14 -> tick == 24;           // continuous charge begins
                case 15, 16, 17 -> tick == 16;               // dash attacks
                case 18 -> tick == 20 || tick == 34;         // spinning swings
                case 19, 21 -> tick == 12 || tick == 24;     // combo swings
                case 22, 23 -> tick == 23 || tick == 33;     // uppercuts
                case 25 -> tick == 4 || tick == 37;          // aerial slam impacts
                case 26 -> tick == 15;                       // opening melee strike
                case 27 -> tick == 20;                       // halberd swing
                case 33 -> tick == 2;                        // grab finisher slam
                default -> false;
            };
        }

        private static void enqueueHalberdLine(LivingEntity boss, long gameTime) {
            double yaw = Math.toRadians(getFloat(readField(boss, "yBodyRot"), boss.getYRot())) + Math.PI / 2.0D;
            HALBERD_LINES.computeIfAbsent(boss.getUUID(), ignored -> new ArrayDeque<>())
                    .addLast(new HalberdLine(boss.getX(), boss.getZ(), yaw, gameTime));
        }

        private static void processHalberdLines(LivingEntity boss, long gameTime) {
            Deque<HalberdLine> lines = HALBERD_LINES.get(boss.getUUID());
            if (lines == null || lines.isEmpty()) {
                return;
            }

            Iterator<HalberdLine> iterator = lines.iterator();
            while (iterator.hasNext()) {
                HalberdLine line = iterator.next();
                if (gameTime < line.nextSpawnAt) {
                    continue;
                }

                double distance = line.nextDistance;
                double x = line.originX + Math.cos(line.yaw) * distance;
                double z = line.originZ + Math.sin(line.yaw) * distance;

                // Reuse Cataclysm's own ground placement and phantom-halberd entity.
                invoke(boss, "spawnHalberd",
                        x, z, boss.getY() - 5.0D, boss.getY() + 3.0D,
                        (float) line.yaw, 0);

                line.nextDistance++;
                line.nextSpawnAt = gameTime + 6L; // 0.3 seconds at 20 TPS
                if (line.nextDistance > 10) {
                    iterator.remove();
                }
            }

            if (lines.isEmpty()) {
                HALBERD_LINES.remove(boss.getUUID());
            }
        }

        private static void handleGrabSequence(ServerLevel level, LivingEntity entity, int state, int attackTick) {
            if (!(entity instanceof Mob boss)) {
                return;
            }

            UUID id = boss.getUUID();
            GrabSequence sequence = GRAB_SEQUENCES.get(id);

            if ((state == 28 || state == 29) && sequence == null) {
                sequence = createGrabSequence(level, boss);
                if (sequence != null) {
                    GRAB_SEQUENCES.put(id, sequence);
                    setTarget(boss, playerById(level, sequence.currentTarget));
                }
            }

            if (sequence == null) {
                return;
            }

            if (state == 28) {
                Player current = playerById(level, sequence.currentTarget);
                if (current == null) {
                    GRAB_SEQUENCES.remove(id);
                    return;
                }
                setTarget(boss, current);
                invoke(boss, "setWeapon", 3);
                if (attackTick >= 26) {
                    invoke(boss, "setAttackState", 29);
                }
                return;
            }

            if (state == 29) {
                Player current = playerById(level, sequence.currentTarget);
                if (current == null) {
                    sequence.failed = true;
                    return;
                }
                setTarget(boss, current);
                UUID activeTarget = sequence.currentTarget;
                if (boss.getPassengers().stream().anyMatch(passenger ->
                        passenger.getUUID().equals(activeTarget))) {
                    sequence.succeeded = true;
                }
                return;
            }

            if (state == 31 || state == 32 || state == 33) {
                UUID activeTarget = sequence.currentTarget;
                if (boss.getPassengers().stream().anyMatch(passenger ->
                        passenger.getUUID().equals(activeTarget))) {
                    sequence.succeeded = true;
                }
                return;
            }

            if (state == 30) {
                sequence.failed = true;
                return;
            }

            if (state == 0) {
                if (!sequence.succeeded || sequence.failed) {
                    GRAB_SEQUENCES.remove(id);
                    return;
                }

                Player next = findNextGrabTarget(level, boss, sequence);
                if (next == null) {
                    GRAB_SEQUENCES.remove(id);
                    return;
                }

                sequence.currentTarget = next.getUUID();
                sequence.succeeded = false;
                sequence.failed = false;
                setTarget(boss, next);
                invoke(boss, "setWeapon", 3);
                setIntField(boss, "grab_cooldown", 0);
                invoke(boss, "setAttackState", 28);
                return;
            }

            if (state != 28 && state != 29 && state != 30 && state != 31 && state != 32 && state != 33) {
                GRAB_SEQUENCES.remove(id);
            }
        }

        private static GrabSequence createGrabSequence(ServerLevel level, Mob boss) {
            List<Player> candidates = nearbyPlayers(level, boss, 9.0D);
            if (candidates.isEmpty()) {
                return null;
            }

            LivingEntity current = getTarget(boss);
            Player first = current instanceof Player player && candidates.contains(player)
                    ? player : candidates.get(0);

            GrabSequence sequence = new GrabSequence();
            sequence.currentTarget = first.getUUID();
            sequence.visited.add(first.getUUID());
            return sequence;
        }

        private static Player findNextGrabTarget(ServerLevel level, Mob boss, GrabSequence sequence) {
            for (Player candidate : nearbyPlayers(level, boss, 9.0D)) {
                if (!sequence.visited.contains(candidate.getUUID())) {
                    sequence.visited.add(candidate.getUUID());
                    return candidate;
                }
            }
            return null;
        }

        private static List<Player> nearbyPlayers(ServerLevel level, Mob boss, double radius) {
            double maxDistance = radius * radius;
            List<Player> players = new ArrayList<>();
            for (Player player : level.players()) {
                if (player.isAlive() && !player.isSpectator()
                        && !player.isCreative() && player.distanceToSqr(boss) <= maxDistance) {
                    players.add(player);
                }
            }
            players.sort(Comparator.comparingDouble(player -> player.distanceToSqr(boss)));
            return players;
        }

        private static Player playerById(ServerLevel level, UUID id) {
            if (id == null) {
                return null;
            }
            Entity entity = level.getEntity(id);
            return entity instanceof Player player && player.isAlive() ? player : null;
        }

        private static void drawRageAura(ServerLevel level, LivingEntity boss) {
            // Server-side wing anchors: the model's wings extend to both sides of
            // the upper back. These moving points follow the boss's body rotation.
            double yaw = Math.toRadians(getFloat(readField(boss, "yBodyRot"), boss.getYRot()));
            double sideX = Math.cos(yaw);
            double sideZ = Math.sin(yaw);
            double forwardX = -Math.sin(yaw);
            double forwardZ = Math.cos(yaw);
            double baseY = boss.getY() + boss.getBbHeight() * 0.70D;
            double pulse = Math.sin(boss.tickCount * 0.18D) * 0.16D;

            for (int side : new int[]{-1, 1}) {
                for (int i = 0; i < 9; i++) {
                    double progress = i / 8.0D;
                    double distance = 0.55D + progress * 4.45D;
                    double featherArc = Math.sin(progress * Math.PI) * 0.62D;
                    double flutter = Math.sin(boss.tickCount * 0.20D + i * 0.58D + side) * 0.18D;
                    double x = boss.getX() + sideX * distance * side - forwardX * 0.18D;
                    double z = boss.getZ() + sideZ * distance * side - forwardZ * 0.18D;
                    double y = baseY + featherArc + pulse + flutter;
                    level.sendParticles(RAGE_DUST, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
                }
            }
        }

        private static void runNetheriteMonstrosity(ServerLevel level, LivingEntity boss) {
            int state = getInt(invoke(boss, "getAttackState"), 0);
            int attackTick = getInt(readField(boss, "attackTicks"), 0);
            // All three enhancement patterns are available from 100% health.
            // They remain attached to the boss's native attack frames.
            if (state == 3 && attackTick == 19) {
                spawnNetheriteFissures(level, boss, 6.0D, 0.18F);
            }
            if (state == 3 && (attackTick == 19 || attackTick == 27 || attackTick == 35)) {
                int pulse = attackTick == 19 ? 1 : attackTick == 27 ? 2 : 3;
                spawnNetheriteShockwave(level, boss, 2.5D + pulse * 1.6D, 0.22F);
            }
            if (state == 9 && attackTick == 9) {
                spawnNetheriteFinalEruption(level, boss);
            }
        }

        private static void spawnNetheriteFissures(ServerLevel level, LivingEntity boss,
                                                   double length, float damageScale) {
            double yaw = Math.toRadians(getFloat(readField(boss, "yBodyRot"), boss.getYRot())) + Math.PI / 2.0D;
            Set<UUID> damagedTargets = new HashSet<>();
            for (int branch = -1; branch <= 1; branch++) {
                double angle = yaw + Math.toRadians(branch * 24.0D);
                double dx = Math.cos(angle);
                double dz = Math.sin(angle);
                for (int step = 1; step <= 8; step++) {
                    double distance = length * step / 8.0D;
                    double x = boss.getX() + dx * distance;
                    double z = boss.getZ() + dz * distance;
                    level.sendParticles(net.minecraft.core.particles.ParticleTypes.LAVA,
                            x, boss.getY() + 0.12D, z, 3, 0.18D, 0.04D, 0.18D, 0.0D);
                    level.sendParticles(net.minecraft.core.particles.ParticleTypes.FLAME,
                            x, boss.getY() + 0.15D, z, 2, 0.12D, 0.03D, 0.12D, 0.005D);
                    damageNetheritePoint(level, boss, x, boss.getY(), z, 0.85D, damageScale, damagedTargets);
                }
            }
        }

        private static void spawnNetheriteShockwave(ServerLevel level, LivingEntity boss,
                                                    double radius, float damageScale) {
            int points = Math.max(24, (int) (radius * 12.0D));
            for (int i = 0; i < points; i++) {
                double angle = Math.PI * 2.0D * i / points;
                double x = boss.getX() + Math.cos(angle) * radius;
                double z = boss.getZ() + Math.sin(angle) * radius;
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.FLAME,
                        x, boss.getY() + 0.12D, z, 2, 0.12D, 0.05D, 0.12D, 0.005D);
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.LAVA,
                        x, boss.getY() + 0.18D, z, 1, 0.08D, 0.03D, 0.08D, 0.0D);
            }
            damageNetheriteRing(level, boss, radius, 1.15D, damageScale);
        }

        private static void spawnNetheriteFinalEruption(ServerLevel level, LivingEntity boss) {
            double radius = 8.0D;
            int points = 64;
            for (int i = 0; i < points; i++) {
                double angle = Math.PI * 2.0D * i / points;
                double distance = 2.0D + (i % 4) * 1.35D;
                double x = boss.getX() + Math.cos(angle) * distance;
                double z = boss.getZ() + Math.sin(angle) * distance;
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.LAVA,
                        x, boss.getY() + 0.25D, z, 4, 0.22D, 0.18D, 0.22D, 0.0D);
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.FLAME,
                        x, boss.getY() + 0.35D, z, 5, 0.28D, 0.16D, 0.28D, 0.015D);
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.SMOKE,
                        x, boss.getY() + 0.65D, z, 2, 0.18D, 0.25D, 0.18D, 0.01D);
            }
            damageNetheriteRing(level, boss, radius, 2.0D, 0.45F);
        }

        private static void damageNetheritePoint(ServerLevel level, LivingEntity boss,
                                                 double x, double y, double z,
                                                 double radius, float damageScale, Set<UUID> damagedTargets) {
            net.minecraft.world.phys.AABB area = new net.minecraft.world.phys.AABB(
                    x - radius, y - 1.0D, z - radius,
                    x + radius, y + 2.5D, z + radius);
            float damage = (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * damageScale);
            for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area)) {
                if (target != boss && target.isAlive() && !boss.isAlliedTo(target)
                        && damagedTargets.add(target.getUUID())) {
                    target.hurt(boss.damageSources().mobAttack(boss), damage);
                }
            }
        }

        private static void damageNetheriteRing(ServerLevel level, LivingEntity boss,
                                                double radius, double thickness, float damageScale) {
            net.minecraft.world.phys.AABB area = boss.getBoundingBox().inflate(radius + thickness, 2.0D, radius + thickness);
            float damage = (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * damageScale);
            double inner = Math.max(0.0D, radius - thickness);
            for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area)) {
                if (target == boss || !target.isAlive() || boss.isAlliedTo(target)) {
                    continue;
                }
                double distance = Math.sqrt(target.distanceToSqr(boss));
                if (distance >= inner && distance <= radius + thickness) {
                    target.hurt(boss.damageSources().mobAttack(boss), damage);
                }
            }
        }

        private static void runScylla(ServerLevel level, LivingEntity boss) {
            int state = getInt(invoke(boss, "getAttackState"), 0);
            int attackTick = getInt(readField(boss, "attackTicks"), 0);
            long gameTime = level.getGameTime();

            // The custom three-leap replay has been removed. Scylla keeps only
            // Cataclysm's original single anchor jump cycle.
            // Disable Scylla's wave attack entirely. Its native AI goal checks this
            // cooldown before starting state 8; force it to stay disabled.
            setIntField(boss, "wave_cooldown", 1_000_000);

            // Continue any queued fan-lightning sequence, one distance ring at a time.
            processScyllaFanLightning(boss, gameTime);

            // Clear any waves left by an earlier attack and cancel state 8 before
            // Scylla processes its native wave attack frames.
            discardScyllaWaves(level, boss);
            if (state == 8) {
                invoke(boss, "setEye", false);
                invoke(boss, "setAttackState", 0);
                return;
            }

            // Keep native spear and non-repeating anchor behavior; only the custom
            // three-consecutive-leap sequence has been removed.
            if (state == 11 && attackTick == 27) {
                spawnRandomScyllaSpears(level, boss, false, 20);
            }
            if (state == 10 && attackTick == 27) {
                spawnRandomScyllaSpears(level, boss, true, 20);
            }
            if (state == 10 && attackTick == 32 && getInt(invoke(boss, "isPhase"), 0) >= 2) {
                // The native phase-2 volley adds two more aimed spears. Add twenty
                // non-homing companions for each of those two native shots.
                spawnRandomScyllaSpears(level, boss, true, 40);
            }
            if (state == 9 && attackTick == 115) {
                strikeNearbyPlayers(level, boss, 20.0D);
            }
            if (state == 18 && attackTick == 39) {
                // State 18 performs its first lightning slam at tick 25 and second at tick 53.
                spawnRadialWaterSpears(level, boss, 20);
            }

            if (boss.getHealth() <= boss.getMaxHealth() * 0.50F
                    && isScyllaBasicAttackFrame(state, attackTick)
                    && LAST_SCYLLA_FAN_TRIGGER.getOrDefault(boss.getUUID(), Long.MIN_VALUE) != gameTime) {
                LAST_SCYLLA_FAN_TRIGGER.put(boss.getUUID(), gameTime);
                enqueueScyllaFanLightning(boss, gameTime);
                processScyllaFanLightning(boss, gameTime);
            }

        }

        private static boolean isScyllaBasicAttackFrame(int state, int tick) {
            return switch (state) {
                case 1, 2 -> tick == 15;
                case 3 -> tick == 16 || tick == 30;
                case 4 -> tick == 16 || tick == 28;
                case 5 -> tick == 17;
                case 7 -> tick == 29 || tick == 40 || tick == 51;
                case 27 -> tick == 11;
                default -> false;
            };
        }

        private static void enqueueScyllaFanLightning(LivingEntity boss, long gameTime) {
            double forwardAngle = Math.toRadians(getFloat(readField(boss, "yBodyRot"), boss.getYRot()))
                    + Math.PI / 2.0D;
            double minY = boss.getY() - 2.0D;
            double maxY = boss.getY() + 5.0D;

            SCYLLA_FAN_QUEUES.computeIfAbsent(boss.getUUID(), ignored -> new ArrayDeque<>())
                    .addLast(new ScyllaLightningFan(
                            boss.getX(), boss.getZ(), minY, maxY, forwardAngle, gameTime));
        }

        private static void processScyllaFanLightning(LivingEntity boss, long gameTime) {
            Deque<ScyllaLightningFan> queue = SCYLLA_FAN_QUEUES.get(boss.getUUID());
            if (queue == null || queue.isEmpty()) {
                return;
            }

            ScyllaLightningFan fan = queue.peekFirst();
            if (gameTime < fan.nextSpawnAt) {
                return;
            }

            double spread = Math.toRadians(70.0D);
            double d = fan.nextDistance;

            // Spawn the three directions at the same radius, starting at one block
            // and moving outward by one block every four ticks (0.2 seconds).
            for (int branch = -1; branch <= 1; branch++) {
                double angle = fan.forwardAngle + branch * spread;
                double dirX = Math.cos(angle);
                double dirZ = Math.sin(angle);
                invoke(boss, "spawnLightning",
                        fan.originX + dirX * d,
                        fan.originZ + dirZ * d,
                        fan.minY, fan.maxY, (float) angle, 0, 2.0F);
            }

            fan.nextDistance++;
            if (fan.nextDistance > 6) {
                queue.removeFirst();
            } else {
                fan.nextSpawnAt = gameTime + 4L;
            }

            if (queue.isEmpty()) {
                SCYLLA_FAN_QUEUES.remove(boss.getUUID());
            }
        }

        private static void discardScyllaWaves(ServerLevel level, LivingEntity boss) {
            List<Entity> waves = level.getEntitiesOfClass(Entity.class,
                    boss.getBoundingBox().inflate(48.0D),
                    entity -> entity.getClass().getName().equals(
                            "com.github.L_Ender.cataclysm.entity.effect.Wave_Entity")
                            && boss.getUUID().equals(invoke(entity, "getOwner") instanceof Entity owner
                            ? owner.getUUID() : null));
            for (Entity wave : waves) {
                wave.discard();
            }
        }

        private static void spawnRandomScyllaSpears(ServerLevel level, LivingEntity boss,
                                                     boolean lightning, int count) {
            // Spawn each spear outside Scylla's hitbox, on the same side as its travel
            // direction. This prevents the extra volley from starting inside the boss.
            double spawnRadius = boss.getBbWidth() * 0.5D + 0.65D;
            double spawnY = boss.getY() + Math.max(boss.getBbHeight() * 0.80D, 1.25D);

            for (int i = 0; i < count; i++) {
                double yaw = ThreadLocalRandom.current().nextDouble(0.0D, Math.PI * 2.0D);
                // Additional spears are angled slightly downward toward the ground.
                double pitch = -0.25D;
                double horizontal = Math.cos(pitch);
                Vec3 direction = new Vec3(Math.cos(yaw) * horizontal,
                        Math.sin(pitch), Math.sin(yaw) * horizontal).normalize();
                double spawnX = boss.getX() + direction.x * spawnRadius;
                double spawnZ = boss.getZ() + direction.z * spawnRadius;
                spawnScyllaSpear(level, boss, lightning, direction, spawnX, spawnY, spawnZ);
            }
        }

        private static void spawnRadialWaterSpears(ServerLevel level, LivingEntity boss, int count) {
            // Keep the circular volley above the ground and outside Scylla's hitbox.
            double spawnRadius = boss.getBbWidth() * 0.5D + 0.65D;
            double spawnY = boss.getY() + Math.max(boss.getBbHeight() * 0.80D, 1.25D);
            for (int i = 0; i < count; i++) {
                double angle = Math.PI * 2.0D * i / count;
                // Added radial water spears also travel slightly downward.
                Vec3 direction = new Vec3(Math.cos(angle), -0.25D, Math.sin(angle)).normalize();
                double spawnX = boss.getX() + direction.x * spawnRadius;
                double spawnZ = boss.getZ() + direction.z * spawnRadius;
                spawnScyllaSpear(level, boss, false, direction, spawnX, spawnY, spawnZ);
            }
        }

        private static void spawnScyllaSpear(ServerLevel level, LivingEntity boss, boolean lightning,
                                              Vec3 direction, double x, double y, double z) {
            String className = lightning ? SCYLLA_LIGHTNING_SPEAR : SCYLLA_WATER_SPEAR;
            try {
                Class<?> spearClass = Class.forName(className);
                Constructor<?> constructor = spearClass.getConstructor(
                        LivingEntity.class, Vec3.class, Level.class, float.class, double.class);

                float damage = (float) configNumber("Scylla", "SpearDamage",
                        boss.getAttributeValue(Attributes.ATTACK_DAMAGE));
                Entity spear = (Entity) constructor.newInstance(boss, direction, level, damage, 2.0D);
                float yaw = (float) (Math.atan2(direction.z, direction.x) * (180.0D / Math.PI)) + 90.0F;
                float pitch = (float) -(Math.atan2(direction.y,
                        Math.sqrt(direction.x * direction.x + direction.z * direction.z))
                        * (180.0D / Math.PI));

                // moveTo synchronizes position, hitbox and rotation before the entity
                // is inserted into the world (setPosRaw through reflection did not).
                spear.moveTo(x, y, z, yaw, pitch);

                if (lightning) {
                    invoke(spear, "setAreaDamage", (float) configNumber("Scylla",
                            "LightningAreaDamage", damage));
                    invoke(spear, "setHpDamage", (float) configNumber("Scylla",
                            "StormHpDamage", 0.0D));
                    invoke(spear, "setAreaRadius", 2.0F);
                } else {
                    invoke(spear, "setTotalBounces", 8);
                }

                level.addFreshEntity(spear);
            } catch (Throwable throwable) {
                reportReflectionError("Scylla " + (lightning ? "lightning" : "water") + " spear", throwable);
            }
        }

        private static void strikeNearbyPlayers(ServerLevel level, LivingEntity boss, double radius) {
            double maxDistance = radius * radius;
            for (Player player : level.players()) {
                if (!player.isAlive() || player.isSpectator()
                        || player.distanceToSqr(boss) > maxDistance) {
                    continue;
                }

                LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
                if (bolt != null) {
                    bolt.moveTo(player.getX(), player.getY(), player.getZ());
                    level.addFreshEntity(bolt);
                }
            }
        }

        private static boolean isEnhanced(Entity entity, String expectedId) {
            if (entity == null) {
                return false;
            }
            boolean tagged = entity.getTags().contains(ENHANCED_TAG)
                    || entity.getPersistentData().getBoolean(ENHANCED_TAG);
            return tagged && expectedId.equals(
                    String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())));
        }
    }

    private static LivingEntity getTarget(LivingEntity entity) {
        if (entity instanceof Mob mob) {
            return mob.getTarget();
        }
        Object target = invoke(entity, "getTarget");
        return target instanceof LivingEntity living ? living : null;
    }

    private static void setTarget(Mob mob, LivingEntity target) {
        mob.setTarget(target);
    }

    private static boolean isEnhanced(Entity entity, String expectedId) {
        return Events.isEnhanced(entity, expectedId);
    }

    private static double configNumber(String group, String key, double fallback) {
        String cacheKey = group + "." + key;
        Double cached = CONFIG_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        double result = fallback;
        try {
            Class<?> configClass = Class.forName("com.github.L_Ender.cataclysm.config.CMCommonConfig");
            Class<?> groupClass = null;
            for (Class<?> nested : configClass.getDeclaredClasses()) {
                if (nested.getSimpleName().equals(group)) {
                    groupClass = nested;
                    break;
                }
            }
            if (groupClass != null) {
                Field valueField = findField(groupClass, key);
                if (valueField != null) {
                    valueField.setAccessible(true);
                    Object value = valueField.get(null);
                    if (value instanceof Number number) {
                        result = number.doubleValue();
                    }
                }
            }
        } catch (Throwable throwable) {
            reportReflectionError("Config read " + cacheKey, throwable);
        }

        CONFIG_CACHE.put(cacheKey, result);
        return result;
    }

    private static Object readField(Object target, String name) {
        if (target == null) {
            return null;
        }
        Field field = findField(target.getClass(), name);
        if (field == null) {
            return null;
        }
        try {
            field.setAccessible(true);
            return field.get(target);
        } catch (Throwable throwable) {
            reportReflectionError("Read field " + name, throwable);
            return null;
        }
    }

    private static boolean setIntField(Object target, String name, int value) {
        if (target == null) {
            return false;
        }
        Field field = findField(target.getClass(), name);
        if (field == null) {
            return false;
        }
        try {
            field.setAccessible(true);
            field.setInt(target, value);
            return true;
        } catch (Throwable throwable) {
            reportReflectionError("Write field " + name, throwable);
            return false;
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static Object invoke(Object target, String name, Object... args) {
        if (target == null) {
            return null;
        }

        Method method = findMethod(target.getClass(), name, args);
        if (method == null) {
            return null;
        }

        try {
            method.setAccessible(true);
            return method.invoke(target, args);
        } catch (Throwable throwable) {
            reportReflectionError("Invoke " + target.getClass().getSimpleName() + "." + name, throwable);
            return null;
        }
    }

    private static Method findMethod(Class<?> type, String name, Object... args) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.getParameterCount() != args.length) {
                    continue;
                }
                Class<?>[] parameters = method.getParameterTypes();
                boolean matches = true;
                for (int i = 0; i < parameters.length; i++) {
                    if (!compatible(parameters[i], args[i])) {
                        matches = false;
                        break;
                    }
                }
                if (matches) {
                    return method;
                }
            }
        }

        for (Method method : type.getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) {
                continue;
            }
            Class<?>[] parameters = method.getParameterTypes();
            boolean matches = true;
            for (int i = 0; i < parameters.length; i++) {
                if (!compatible(parameters[i], args[i])) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return method;
            }
        }
        return null;
    }

    private static boolean compatible(Class<?> parameter, Object argument) {
        if (argument == null) {
            return !parameter.isPrimitive();
        }
        if (parameter.isInstance(argument)) {
            return true;
        }
        if (!parameter.isPrimitive()) {
            return false;
        }
        return (parameter == int.class && argument instanceof Integer)
                || (parameter == long.class && argument instanceof Long)
                || (parameter == float.class && argument instanceof Float)
                || (parameter == double.class && argument instanceof Double)
                || (parameter == boolean.class && argument instanceof Boolean)
                || (parameter == byte.class && argument instanceof Byte)
                || (parameter == short.class && argument instanceof Short)
                || (parameter == char.class && argument instanceof Character);
    }

    private static int getInt(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static float getFloat(Object value, float fallback) {
        return value instanceof Number number ? number.floatValue() : fallback;
    }

    private static void reportReflectionError(String key, Throwable throwable) {
        if (REPORTED_REFLECTION_ERRORS.add(key)) {
            LOGGER.error("[Cataclysm Boss Enhancement] " + key, throwable);
        }
    }

    private static final class HalberdLine {
        private final double originX;
        private final double originZ;
        private final double yaw;
        private int nextDistance = 1;
        private long nextSpawnAt;

        private HalberdLine(double originX, double originZ, double yaw, long gameTime) {
            this.originX = originX;
            this.originZ = originZ;
            this.yaw = yaw;
            this.nextSpawnAt = gameTime;
        }
    }

    private static final class ScyllaLightningFan {
        private final double originX;
        private final double originZ;
        private final double minY;
        private final double maxY;
        private final double forwardAngle;
        private int nextDistance = 1;
        private long nextSpawnAt;

        private ScyllaLightningFan(double originX, double originZ, double minY, double maxY,
                                   double forwardAngle, long nextSpawnAt) {
            this.originX = originX;
            this.originZ = originZ;
            this.minY = minY;
            this.maxY = maxY;
            this.forwardAngle = forwardAngle;
            this.nextSpawnAt = nextSpawnAt;
        }
    }

    private static final class GrabSequence {
        private final Set<UUID> visited = new HashSet<>();
        private UUID currentTarget;
        private boolean succeeded;
        private boolean failed;
    }
}
