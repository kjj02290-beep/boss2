package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side Ignis enhancements. Animation hit frames are read from the
 * Cataclysm entity at runtime so this mod does not need client-side classes.
 */
@Mod.EventBusSubscriber(modid = BossEnhancementMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class IgnisEnhancement {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String BOSS_ID = "cataclysm:ignis";
    private static final UUID PHASE_THREE_SPEED_ID = UUID.fromString("e71d9b8e-1c9d-4a54-9a27-3d34a2c6e901");
    private static final DustParticleOptions SLASH_DUST =
            new DustParticleOptions(new Vector3f(1.0F, 0.08F, 0.025F), 1.8F);
    private static final DustParticleOptions PHASE_TWO_DUST =
            new DustParticleOptions(new Vector3f(0.34F, 0.78F, 1.0F), 2.0F);
    private static final DustParticleOptions PHASE_THREE_DUST =
            new DustParticleOptions(new Vector3f(0.62F, 0.91F, 1.0F), 2.15F);

    private static final Map<String, int[]> HIT_FRAMES = Map.ofEntries(
            Map.entry("SWING_ATTACK", new int[]{24}),
            Map.entry("HORIZONTAL_SWING_ATTACK", new int[]{31}),
            Map.entry("SWING_ATTACK_SOUL", new int[]{18}),
            Map.entry("SWING_ATTACK_BERSERK", new int[]{17}),
            Map.entry("HORIZONTAL_SWING_ATTACK_SOUL", new int[]{27}),
            Map.entry("HORIZONTAL_SMALL_SWING_ATTACK", new int[]{19}),
            Map.entry("HORIZONTAL_SMALL_SWING_ALT_ATTACK2", new int[]{13}),
            Map.entry("SPIN_ATTACK", new int[]{14}),
            Map.entry("SHIELD_SMASH_ATTACK", new int[]{34, 37, 40}),
            Map.entry("SMASH", new int[]{5}),
            Map.entry("REINFORCED_SMASH", new int[]{46}),
            Map.entry("REINFORCED_SMASH_SOUL", new int[]{46}),
            Map.entry("REINFORCED_SMASH_IN_AIR", new int[]{23, 53}),
            Map.entry("REINFORCED_SMASH_IN_AIR_SOUL", new int[]{23, 53}),
            Map.entry("STRIKE", new int[]{31, 36, 38, 40, 42, 44, 46, 48}),
            Map.entry("SHIELD_BREAK_STRIKE", new int[]{44, 49, 51, 53, 55, 57, 59, 61}),
            Map.entry("POKE_ATTACK", new int[]{39}),
            Map.entry("POKE_ATTACK2", new int[]{34}),
            Map.entry("POKE_ATTACK3", new int[]{29}),
            Map.entry("BODY_CHECK_ATTACK1", new int[]{25}),
            Map.entry("BODY_CHECK_ATTACK2", new int[]{25}),
            Map.entry("BODY_CHECK_ATTACK3", new int[]{25}),
            Map.entry("BODY_CHECK_ATTACK4", new int[]{25}),
            Map.entry("BODY_CHECK_ATTACK_SOUL1", new int[]{21}),
            Map.entry("BODY_CHECK_ATTACK_SOUL2", new int[]{21}),
            Map.entry("BODY_CHECK_ATTACK_SOUL3", new int[]{21}),
            Map.entry("BODY_CHECK_ATTACK_SOUL4", new int[]{21}),
            Map.entry("SWING_UPPERCUT", new int[]{32}),
            Map.entry("SWING_UPPERSLASH", new int[]{24, 26, 28, 30}),
            Map.entry("EARTH_SHUDDERS_ATTACK", new int[]{32, 73, 117}),
            Map.entry("ULTIMATE_ATTACK", new int[]{74}),
            Map.entry("COMBO1", new int[]{19, 38, 61, 76}),
            Map.entry("COMBO2", new int[]{32, 59, 74, 108})
    );

    private static final Map<UUID, String> LAST_HIT_FRAME = new HashMap<>();
    private static final Map<UUID, List<SlashWave>> ACTIVE_WAVES = new HashMap<>();
    private static final Map<UUID, List<FlameZone>> ACTIVE_FLAME_ZONES = new HashMap<>();
    private static final Set<UUID> AIR_SMASH_WAS_AIRBORNE = new HashSet<>();
    private static final Set<String> REPORTED_ERRORS = new HashSet<>();

    private IgnisEnhancement() {
    }

    public static void tick(ServerLevel level, LivingEntity boss) {
        if (!isEnhancedIgnis(boss)) {
            return;
        }

        String animation = readAnimationName(boss);
        int animationTick = readIntMethod(boss, "getAnimationTick", -1);
        int phase = readIntMethod(boss, "getBossPhase", 0);

        applyPhaseThreeSpeed(boss, phase >= 2);
        if (phase >= 2) {
            // Phase three chains attacks without the normal cooldown pauses.
            // Keep the native ultimate cooldown intact. Resetting it every tick causes
            // Ignis's AI (which checks the ultimate first) to choose only the ultimate in phase three.
            for (String field : new String[]{"air_smash_cooldown", "body_check_cooldown",
                    "poke_cooldown", "counter_strike_cooldown", "horizontal_small_swing_cooldown",
                    "horizontal_swing_cooldown", "magic_cooldown", "earth_shudders_cooldown",
                    "sword_dance_cooldown", "reinforced_smash_cooldown"}) {
                setIntField(boss, field, 0);
            }
        }
        if (boss.tickCount % 20 == 0) {
            clearNearbyFireBlocks(level, boss, phase > 0);
        }

        // Draw the Ignis wing-bone silhouette in every phase; the color follows
        // the boss's actual phase (red in phase 1, cyan in phases 2 and 3).
        if (boss.tickCount % 3 == 0 && (boss.tickCount / 3) % 5 != 0) {
            drawIgnisWingSkeleton(level, boss, phase);
        }

        // The aerial reinforced smash's custom circles are created only after the
        // boss has actually left the ground and then landed again.
        boolean airSmash = animation.startsWith("REINFORCED_SMASH_IN_AIR");
        if (!airSmash) {
            AIR_SMASH_WAS_AIRBORNE.remove(boss.getUUID());
        } else if (!boss.onGround()) {
            AIR_SMASH_WAS_AIRBORNE.add(boss.getUUID());
        } else if (AIR_SMASH_WAS_AIRBORNE.remove(boss.getUUID())) {
            createFourDirectionalFlameStrikes(level, boss, phase > 0);
        }

        int[] hitFrames = HIT_FRAMES.get(animation);
        if (hitFrames != null) {
            for (int frame : hitFrames) {
                if (animationTick == frame) {
                    // Include the animation's start tick so the same move can
                    // trigger again when Ignis selects it for a later attack.
                    String key = animation + ":" + frame + ":" + (boss.tickCount - animationTick);
                    if (!key.equals(LAST_HIT_FRAME.get(boss.getUUID()))) {
                        LAST_HIT_FRAME.put(boss.getUUID(), key);
                        if (!animation.toUpperCase(java.util.Locale.ROOT).contains("SHIELD")) {
                            createSlashWave(level, boss, phase);
                        }
                    }
                    break;
                }
            }
        }

        processSlashWaves(level, boss);
        processFlameZones(level, boss);
    }

    private static void createFourDirectionalFlameStrikes(ServerLevel level, LivingEntity boss, boolean soul) {
        // Spawn a restrained landing pattern: two circles per cardinal direction,
        // with four clear blocks between consecutive circles.
        double[][] directions = {{1.0D, 0.0D}, {-1.0D, 0.0D}, {0.0D, 1.0D}, {0.0D, -1.0D}};
        int[] distances = {4, 8};
        double minY = boss.getY() - 8.0D;
        double maxY = boss.getY() + 8.0D;
        float damage = (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * 2.0D);

        // One circle marks the exact landing point.
        spawnFlameZone(level, boss, boss.getX(), boss.getZ(), damage);
        invokeFlameStrike(boss, boss.getX(), boss.getZ(), minY, maxY, 0.0F,
                30, 0, 0, 5.0F, soul);
        tuneFlameStrikeDamage(level, boss, boss.getX(), boss.getZ(), minY, maxY, damage);

        for (double[] direction : directions) {
            for (int distance : distances) {
                double x = boss.getX() + direction[0] * distance;
                double z = boss.getZ() + direction[1] * distance;
                spawnFlameZone(level, boss, x, z, damage);
                invokeFlameStrike(boss, x, z, minY, maxY, 0.0F,
                        30, 0, 0, 5.0F, soul);
                tuneFlameStrikeDamage(level, boss, x, z, minY, maxY, damage);
            }
        }
    }

    private static boolean invokeFlameStrike(LivingEntity boss, double x, double z,
                                             double minY, double maxY, float rotation,
                                             int duration, int wait, int delay, float radius, boolean soul) {
        for (Class<?> type = boss.getClass(); type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (!method.getName().equals("spawnFlameStrike") || method.getParameterCount() != 10) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    method.invoke(boss, x, z, minY, maxY, rotation,
                            duration, wait, delay, radius, soul);
                    return true;
                } catch (Throwable throwable) {
                    reportOnce("invoke-native-flame-strike", throwable);
                    return false;
                }
            }
        }
        reportOnce("native-flame-strike-not-found",
                new NoSuchMethodException("Ignis.spawnFlameStrike"));
        return false;
    }

    private static void spawnFlameZone(ServerLevel level, LivingEntity boss,
                                        double x, double z, float damage) {
        ACTIVE_FLAME_ZONES.computeIfAbsent(boss.getUUID(), ignored -> new ArrayList<>())
                .add(new FlameZone(x, boss.getY(), z, damage));
    }

    private static void processFlameZones(ServerLevel level, LivingEntity boss) {
        List<FlameZone> zones = ACTIVE_FLAME_ZONES.get(boss.getUUID());
        if (zones == null || zones.isEmpty()) {
            return;
        }

        Iterator<FlameZone> iterator = zones.iterator();
        while (iterator.hasNext()) {
            FlameZone zone = iterator.next();
            zone.age++;
            if (zone.age % 6 == 0) {
                AABB area = new AABB(zone.x - 2.0D, zone.y - 1.0D, zone.z - 2.0D,
                        zone.x + 2.0D, zone.y + 3.0D, zone.z + 2.0D);
                for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area)) {
                    double dx = target.getX() - zone.x;
                    double dz = target.getZ() - zone.z;
                    if (target == boss || !target.isAlive() || boss.isAlliedTo(target)
                            || dx * dx + dz * dz > 4.0D) {
                        continue;
                    }
                    setIntField(target, "invulnerableTime", 0);
                    target.hurt(boss.damageSources().mobAttack(boss), zone.damage);
                }
            }
            if (zone.age >= 30) {
                iterator.remove();
            }
        }
        if (zones.isEmpty()) {
            ACTIVE_FLAME_ZONES.remove(boss.getUUID());
        }
    }

    private static void tuneFlameStrikeDamage(ServerLevel level, LivingEntity boss,
                                              double x, double z, double minY, double maxY,
                                              float damage) {
        AABB search = new AABB(x - 1.0D, minY - 1.0D, z - 1.0D,
                x + 1.0D, maxY + 1.0D, z + 1.0D);
        for (Entity entity : level.getEntitiesOfClass(Entity.class, search)) {
            if (!entity.getClass().getSimpleName().equals("Flame_Strike_Entity")
                    || invoke(entity, "getOwner") != boss
                    || entity.distanceToSqr(x, entity.getY(), z) > 1.0D) {
                continue;
            }
            invokeWithArgs(entity, "setDamage", 0.0F);
            invokeWithArgs(entity, "setHpDamage", 0.0F);
        }
    }

    private static void clearNearbyFireBlocks(ServerLevel level, LivingEntity boss, boolean soul) {
        // Only ordinary minecraft:fire is removed; soul fire and lava are untouched.
        int centerX = net.minecraft.util.Mth.floor(boss.getX());
        int centerY = net.minecraft.util.Mth.floor(boss.getY());
        int centerZ = net.minecraft.util.Mth.floor(boss.getZ());
        int removed = 0;
        for (int x = centerX - 30; x <= centerX + 30 && removed < 12; x++) {
            for (int z = centerZ - 30; z <= centerZ + 30 && removed < 12; z++) {
                int dx = x - centerX;
                int dz = z - centerZ;
                if (dx * dx + dz * dz > 30 * 30) {
                    continue;
                }
                for (int y = centerY - 4; y <= centerY + 6 && removed < 12; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).is(Blocks.FIRE)) {
                        continue;
                    }
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                    invokeFlameStrike(boss, x + 0.5D, z + 0.5D,
                            y - 2.0D, y + 3.0D, 0.0F, 10, 0, 0, 2.0F, soul);
                    removed++;
                }
            }
        }
    }

    private static void applyPhaseThreeSpeed(LivingEntity boss, boolean enabled) {
        var attribute = boss.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attribute == null) {
            return;
        }
        if (enabled) {
            if (attribute.getModifier(PHASE_THREE_SPEED_ID) == null) {
                attribute.addTransientModifier(new AttributeModifier(PHASE_THREE_SPEED_ID,
                        "boss2.ignis.phase3_speed", 0.20D, AttributeModifier.Operation.MULTIPLY_TOTAL));
            }
        } else if (attribute.getModifier(PHASE_THREE_SPEED_ID) != null) {
            attribute.removeModifier(PHASE_THREE_SPEED_ID);
        }
    }

    private static void setIntField(Object target, String name, int value) {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.setInt(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable throwable) {
                reportOnce("set-field-" + name, throwable);
                return;
            }
        }
    }

    private static Object invokeWithArgs(Object target, String name, Object... args) {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.getParameterCount() != args.length) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    return method.invoke(target, args);
                } catch (IllegalArgumentException ignored) {
                } catch (Throwable throwable) {
                    reportOnce("invoke-args-" + name, throwable);
                    return null;
                }
            }
        }
        return null;
    }

    private static void createSlashWave(ServerLevel level, LivingEntity boss, int phase) {
        double yaw = Math.toRadians(readBodyYaw(boss)) + Math.PI / 2.0D;
        Vec3 direction = new Vec3(Math.cos(yaw), 0.0D, Math.sin(yaw)).normalize();
        Vec3 origin = new Vec3(boss.getX(), boss.getY() + Math.max(1.1D, boss.getBbHeight() * 0.42D),
                boss.getZ()).add(direction.scale(1.4D));

        boolean soulFlame = phase > 0; // Cataclysm phase 0 is phase one; phases 1-2 are phases two and three.
        DustParticleOptions color = phaseDust(phase);
        float damage = Math.max(1.0F,
                (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.55D));
        ACTIVE_WAVES.computeIfAbsent(boss.getUUID(), ignored -> new ArrayList<>())
                .add(new SlashWave(origin, direction, soulFlame, color, damage));
    }

    private static void processSlashWaves(ServerLevel level, LivingEntity boss) {
        List<SlashWave> waves = ACTIVE_WAVES.get(boss.getUUID());
        if (waves == null || waves.isEmpty()) {
            return;
        }

        Iterator<SlashWave> iterator = waves.iterator();
        while (iterator.hasNext()) {
            SlashWave wave = iterator.next();
            wave.distance += 0.55D;
            Vec3 side = new Vec3(-wave.direction.z, 0.0D, wave.direction.x);
            double radius = 3.0D;
            // Keep hit detection every tick, but emit visuals on four out of every five ticks.
            boolean emitParticles = boss.tickCount % 5 != 0;
            // A horizontal half-circle opens left-to-right and advances forward as one wave.
            for (int segment = 0; segment <= 18; segment++) {
                double angle = Math.PI * segment / 18.0D;
                double lateral = Math.cos(angle) * radius;
                double forwardBulge = Math.sin(angle) * radius;
                Vec3 point = wave.origin
                        .add(wave.direction.scale(wave.distance + forwardBulge))
                        .add(side.scale(lateral));

                if (emitParticles) {
                    level.sendParticles(wave.color, point.x, point.y, point.z,
                            2, 0.035D, 0.035D, 0.035D, 0.0D);
                    level.sendParticles(wave.soulFlame ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.FLAME,
                            point.x, point.y, point.z, 1,
                            0.025D, 0.035D, 0.025D, 0.002D);
                }

                AABB hitBox = new AABB(point.x - 0.65D, point.y - 0.8D, point.z - 0.65D,
                        point.x + 0.65D, point.y + 0.8D, point.z + 0.65D);
                for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, hitBox)) {
                    if (target == boss || !target.isAlive() || boss.isAlliedTo(target)
                            || !wave.hitTargets.add(target.getUUID())) {
                        continue;
                    }
                    if (target.hurt(boss.damageSources().mobAttack(boss), wave.damage) && emitParticles) {
                        level.sendParticles(wave.soulFlame ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.FLAME,
                                target.getX(), target.getY() + target.getBbHeight() * 0.5D, target.getZ(),
                                8, 0.18D, 0.20D, 0.18D, 0.025D);
                    }
                }
            }

            if (wave.distance >= 15.0D) {
                iterator.remove();
            }
        }

        if (waves.isEmpty()) {
            ACTIVE_WAVES.remove(boss.getUUID());
        }
    }

    private static DustParticleOptions phaseDust(int phase) {
        if (phase >= 2) {
            return PHASE_THREE_DUST;
        }
        return phase == 1 ? PHASE_TWO_DUST : SLASH_DUST;
    }

    private static void drawIgnisWingSkeleton(ServerLevel level, LivingEntity boss, int phase) {
        // Keep the wings at shoulder height, anchored behind the torso.
        // The upper row alone is 20% smaller; all wing paths sweep backward by 20 degrees.
        double scale = boss.getBbWidth() / 12.0D * 0.90D;
        double centerY = boss.getY() + boss.getBbHeight() * 0.75D;
        double yaw = Math.toRadians(readBodyYaw(boss));
        double sideX = Math.cos(yaw);
        double sideZ = Math.sin(yaw);
        double backX = Math.sin(yaw);
        double backZ = -Math.cos(yaw);
        double[][] upper = {{6,0},{18,4.8D},{22.8D,10.4D},{25.2D,18.4D},{24.4D,22.4D}};
        double[][] middle = {{6,-1},{17,-1},{30,4}};
        double[][] lower = {{6,-1},{16,-7},{28,-9}};
        DustParticleOptions dust = phaseDust(phase);

        for (int side : new int[]{-1, 1}) {
            drawWingPath(level, boss, upper, side, 6.0D, scale, centerY, sideX, sideZ, backX, backZ, dust, true);
            drawWingPath(level, boss, middle, side, 6.0D, scale, centerY, sideX, sideZ, backX, backZ, dust, true);
            drawWingPath(level, boss, lower, side, 6.0D, scale, centerY, sideX, sideZ, backX, backZ, dust, true);
        }
    }

    private static void drawWingPath(ServerLevel level, LivingEntity boss, double[][] points,
                                     int side, double rootX, double scale, double centerY,
                                     double sideX, double sideZ, double backX, double backZ,
                                     DustParticleOptions dust, boolean smooth) {
        for (int segment = 0; segment < points.length - 1; segment++) {
            double[] p1 = points[segment];
            double[] p2 = points[segment + 1];
            double[] p0 = points[Math.max(0, segment - 1)];
            double[] p3 = points[Math.min(points.length - 1, segment + 2)];
            double distance = Math.hypot(p2[0] - p1[0], p2[1] - p1[1]) * scale;
            int samples = Math.max(2, (int) Math.ceil(distance * 1.6D));
            for (int step = 0; step <= samples; step++) {
                double t = step / (double) samples;
                double x;
                double y;
                if (smooth) {
                    double t2 = t * t;
                    double t3 = t2 * t;
                    x = 0.5D * ((2.0D * p1[0])
                            + (-p0[0] + p2[0]) * t
                            + (2.0D*p0[0] - 5.0D*p1[0] + 4.0D*p2[0] - p3[0]) * t2
                            + (-p0[0] + 3.0D*p1[0] - 3.0D*p2[0] + p3[0]) * t3);
                    y = 0.5D * ((2.0D * p1[1])
                            + (-p0[1] + p2[1]) * t
                            + (2.0D*p0[1] - 5.0D*p1[1] + 4.0D*p2[1] - p3[1]) * t2
                            + (-p0[1] + 3.0D*p1[1] - 3.0D*p2[1] + p3[1]) * t3);
                } else {
                    x = p1[0] + (p2[0] - p1[0]) * t;
                    y = p1[1] + (p2[1] - p1[1]) * t;
                }
                double lateral = (x - rootX) * scale;
                double rearward = 0.45D + Math.abs(lateral) * Math.tan(Math.toRadians(20.0D));
                double worldX = boss.getX() + sideX * (lateral * side) + backX * rearward;
                double worldZ = boss.getZ() + sideZ * (lateral * side) + backZ * rearward;
                double worldY = centerY + y * scale;
                level.sendParticles(dust, worldX, worldY, worldZ,
                        1, 0.004D, 0.004D, 0.004D, 0.0D);
            }
        }
    }

    @SubscribeEvent
    public static void onIgnisAerialStrikeJoin(EntityJoinLevelEvent event) {
        Entity entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel)
                || !entity.getClass().getSimpleName().equals("Flame_Strike_Entity")) {
            return;
        }
        Object owner = invoke(entity, "getOwner");
        if (owner instanceof LivingEntity ignis && isEnhancedIgnis(ignis)
                && readAnimationName(ignis).startsWith("REINFORCED_SMASH_IN_AIR")
                && (readIntMethod(ignis, "getAnimationTick", 0) < 53 || !ignis.onGround())) {
            // Discard the native airborne warning circles; the spaced custom pattern
            // is emitted by the landing detector in tick().
            entity.discard();
        }
    }

    @SubscribeEvent
    public static void onBossDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (isEnhancedIgnis(entity)) {
            LAST_HIT_FRAME.remove(entity.getUUID());
            ACTIVE_WAVES.remove(entity.getUUID());
            ACTIVE_FLAME_ZONES.remove(entity.getUUID());
            AIR_SMASH_WAS_AIRBORNE.remove(entity.getUUID());
            applyPhaseThreeSpeed(entity, false);
        }
    }

    private static boolean isEnhancedIgnis(Entity entity) {
        if (entity == null || !(entity.getTags().contains(BossEnhancementMod.ENHANCED_TAG)
                || entity.getPersistentData().getBoolean(BossEnhancementMod.ENHANCED_TAG))) {
            return false;
        }
        var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return key != null && BOSS_ID.equals(key.toString());
    }

    private static String readAnimationName(LivingEntity boss) {
        Object animation = invoke(boss, "getAnimation");
        if (animation == null) {
            return "";
        }
        for (Class<?> type = boss.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) || !field.getType().isInstance(animation)) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    if (field.get(null) == animation) {
                        return field.getName();
                    }
                } catch (Throwable throwable) {
                    reportOnce("read-animation-" + field.getName(), throwable);
                }
            }
        }
        return "";
    }

    private static double readBodyYaw(LivingEntity boss) {
        for (Class<?> type = boss.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField("yBodyRot");
                field.setAccessible(true);
                Object value = field.get(boss);
                if (value instanceof Number number) {
                    return number.doubleValue();
                }
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable throwable) {
                reportOnce("read-body-yaw", throwable);
                break;
            }
        }
        return boss.getYRot();
    }

    private static int readIntMethod(Object target, String methodName, int fallback) {
        Object value = invoke(target, methodName);
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static Object invoke(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            Method method = target.getClass().getMethod(name);
            method.setAccessible(true);
            return method.invoke(target);
        } catch (Throwable throwable) {
            reportOnce("invoke-" + name, throwable);
            return null;
        }
    }

    private static void reportOnce(String key, Throwable throwable) {
        if (REPORTED_ERRORS.add(key)) {
            LOGGER.error("[Ignis Enhancement] " + key, throwable);
        }
    }

    private static final class FlameZone {
        private final double x;
        private final double y;
        private final double z;
        private final float damage;
        private int age;

        private FlameZone(double x, double y, double z, float damage) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.damage = damage;
        }
    }

    private static final class SlashWave {
        private final Vec3 origin;
        private final Vec3 direction;
        private final boolean soulFlame;
        private final DustParticleOptions color;
        private final float damage;
        private final Set<UUID> hitTargets = new HashSet<>();
        private double distance;

        private SlashWave(Vec3 origin, Vec3 direction, boolean soulFlame,
                          DustParticleOptions color, float damage) {
            this.origin = origin;
            this.direction = direction;
            this.soulFlame = soulFlame;
            this.color = color;
            this.damage = damage;
        }
    }
}
