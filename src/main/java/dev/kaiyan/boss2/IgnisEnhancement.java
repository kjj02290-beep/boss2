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
    private static final DustParticleOptions BLUE_SLASH_DUST =
            new DustParticleOptions(new Vector3f(0.38F, 0.78F, 1.0F), 2.0F);
    private static final DustParticleOptions WING_DUST =
            new DustParticleOptions(new Vector3f(0.38F, 0.78F, 1.0F), 2.0F);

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

        if (phase >= 2 && boss.tickCount % 3 == 0) {
            drawPhaseThreeWings(level, boss);
            drawAdditionalWingLayer(level, boss, 1);
            drawAdditionalWingLayer(level, boss, 2);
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
                        if (animation.startsWith("REINFORCED_SMASH_IN_AIR") && frame == 53) {
                            createFourDirectionalFlameStrikes(level, boss, phase > 0);
                        }
                        if (!animation.toUpperCase(java.util.Locale.ROOT).contains("SHIELD")) {
                            createSlashWave(level, boss, phase);
                        }
                    }
                    break;
                }
            }
        }

        processSlashWaves(level, boss);
    }

    private static void createFourDirectionalFlameStrikes(ServerLevel level, LivingEntity boss, boolean soul) {
        // Reuse Ignis's native Flame_Strike_Entity: four straight rows, ten circles per row.
        double[][] directions = {{1.0D, 0.0D}, {-1.0D, 0.0D}, {0.0D, 1.0D}, {0.0D, -1.0D}};
        double minY = boss.getY() - 8.0D;
        double maxY = boss.getY() + 8.0D;
        float damage = (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * 2.0D);

        for (double[] direction : directions) {
            for (int distance = 1; distance <= 10; distance++) {
                double x = boss.getX() + direction[0] * distance;
                double z = boss.getZ() + direction[1] * distance;
                if (invokeFlameStrike(boss, x, z, minY, maxY, 0.0F,
                        30, 68, 0, 5.0F, soul)) {
                    tuneFlameStrikeDamage(level, boss, x, z, minY, maxY, damage);
                }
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
            invokeWithArgs(entity, "setDamage", damage);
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
        DustParticleOptions color = soulFlame ? BLUE_SLASH_DUST : SLASH_DUST;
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
            // A horizontal half-circle opens left-to-right and advances forward as one wave.
            for (int segment = 0; segment <= 18; segment++) {
                double angle = Math.PI * segment / 18.0D;
                double lateral = Math.cos(angle) * radius;
                double forwardBulge = Math.sin(angle) * radius;
                Vec3 point = wave.origin
                        .add(wave.direction.scale(wave.distance + forwardBulge))
                        .add(side.scale(lateral));

                level.sendParticles(wave.color, point.x, point.y, point.z,
                        2, 0.035D, 0.035D, 0.035D, 0.0D);
                level.sendParticles(wave.soulFlame ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.FLAME,
                        point.x, point.y, point.z, 1,
                        0.025D, 0.035D, 0.025D, 0.002D);

                AABB hitBox = new AABB(point.x - 0.65D, point.y - 0.8D, point.z - 0.65D,
                        point.x + 0.65D, point.y + 0.8D, point.z + 0.65D);
                for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, hitBox)) {
                    if (target == boss || !target.isAlive() || boss.isAlliedTo(target)
                            || !wave.hitTargets.add(target.getUUID())) {
                        continue;
                    }
                    if (target.hurt(boss.damageSources().mobAttack(boss), wave.damage)) {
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

    private static void drawPhaseThreeWings(ServerLevel level, LivingEntity boss) {
        double yaw = Math.toRadians(readBodyYaw(boss));
        double sideX = Math.cos(yaw);
        double sideZ = Math.sin(yaw);
        double backX = Math.sin(yaw);
        double backZ = -Math.cos(yaw);
        double baseY = boss.getY() + boss.getBbHeight() * 0.68D;
        double flap = Math.sin(boss.tickCount * 0.14D) * 0.07D;

        for (int wingSide : new int[]{-1, 1}) {
            double rootX = boss.getX() + sideX * wingSide * 0.42D + backX * 0.20D;
            double rootZ = boss.getZ() + sideZ * wingSide * 0.42D + backZ * 0.20D;

            // Sparse upper/lower contours keep the blue wing silhouette readable
            // without flooding the area with particles.
            for (int step = 0; step <= 8; step++) {
                double progress = step / 8.0D;
                double span = 0.55D + progress * 4.65D;
                double sweep = 0.12D + progress * 0.80D;
                double angle = flap * wingSide * progress * 0.04D;
                double outwardX = sideX * wingSide * Math.cos(angle) + backX * Math.sin(angle);
                double outwardZ = sideZ * wingSide * Math.cos(angle) + backZ * Math.sin(angle);
                double depthX = backX * Math.cos(angle) - sideX * wingSide * Math.sin(angle);
                double depthZ = backZ * Math.cos(angle) - sideZ * wingSide * Math.sin(angle);
                double centerX = rootX + outwardX * span + depthX * sweep;
                double centerZ = rootZ + outwardZ * span + depthZ * sweep;
                double centerY = baseY + 0.10D + 2.55D * Math.pow(progress, 2.1D)
                        + flap * progress;
                double featherWidth = 0.22D + Math.sin(progress * Math.PI) * 0.95D;

                level.sendParticles(WING_DUST,
                        centerX + depthX * featherWidth * 0.34D,
                        centerY + featherWidth * 0.22D,
                        centerZ + depthZ * featherWidth * 0.34D,
                        1, 0.006D, 0.008D, 0.006D, 0.0D);
                level.sendParticles(WING_DUST,
                        centerX - depthX * featherWidth * 0.34D,
                        centerY - featherWidth * 0.22D,
                        centerZ - depthZ * featherWidth * 0.34D,
                        1, 0.006D, 0.008D, 0.006D, 0.0D);
            }

            // Three short feather marks provide a little interior detail, with open space between them.
            for (int feather = 0; feather < 3; feather++) {
                double progress = 0.22D + feather * 0.23D;
                double span = 0.55D + progress * 4.65D;
                double sweep = 0.12D + progress * 0.80D;
                double x = rootX + sideX * wingSide * span + backX * sweep;
                double z = rootZ + sideZ * wingSide * span + backZ * sweep;
                double y = baseY + 0.10D + 2.55D * Math.pow(progress, 2.1D) + flap * progress;
                double featherX = x + backX * 0.52D - sideX * wingSide * 0.28D;
                double featherZ = z + backZ * 0.52D - sideZ * wingSide * 0.28D;
                level.sendParticles(WING_DUST, featherX, y - 0.12D, featherZ,
                        1, 0.006D, 0.008D, 0.006D, 0.0D);
            }
        }
    }

    private static void drawAdditionalWingLayer(ServerLevel level, LivingEntity boss, int layer) {
        double yaw = Math.toRadians(readBodyYaw(boss));
        double sideX = Math.cos(yaw);
        double sideZ = Math.sin(yaw);
        double backX = Math.sin(yaw);
        double backZ = -Math.cos(yaw);

        // Two exact-style copies sit below the untouched original, progressively flatter and shorter.
        double baseY = boss.getY() + boss.getBbHeight() * 0.68D - 0.55D * layer;
        double verticalRise = layer == 1 ? 2.00D : 1.55D;
        double spanLength = layer == 1 ? 4.30D : 3.95D;
        double flap = Math.sin(boss.tickCount * 0.14D) * 0.07D;

        for (int wingSide : new int[]{-1, 1}) {
            double rootX = boss.getX() + sideX * wingSide * 0.42D + backX * 0.20D;
            double rootZ = boss.getZ() + sideZ * wingSide * 0.42D + backZ * 0.20D;

            for (int step = 0; step <= 8; step++) {
                double progress = step / 8.0D;
                double span = 0.55D + progress * spanLength;
                double sweep = 0.12D + progress * 0.80D;
                double angle = flap * wingSide * progress * 0.04D;
                double outwardX = sideX * wingSide * Math.cos(angle) + backX * Math.sin(angle);
                double outwardZ = sideZ * wingSide * Math.cos(angle) + backZ * Math.sin(angle);
                double depthX = backX * Math.cos(angle) - sideX * wingSide * Math.sin(angle);
                double depthZ = backZ * Math.cos(angle) - sideZ * wingSide * Math.sin(angle);
                double centerX = rootX + outwardX * span + depthX * sweep;
                double centerZ = rootZ + outwardZ * span + depthZ * sweep;
                double centerY = baseY + 0.10D + verticalRise * Math.pow(progress, 2.1D)
                        + flap * progress;
                double featherWidth = 0.22D + Math.sin(progress * Math.PI) * 0.95D;

                level.sendParticles(WING_DUST,
                        centerX + depthX * featherWidth * 0.34D,
                        centerY + featherWidth * 0.22D,
                        centerZ + depthZ * featherWidth * 0.34D,
                        1, 0.006D, 0.008D, 0.006D, 0.0D);
                level.sendParticles(WING_DUST,
                        centerX - depthX * featherWidth * 0.34D,
                        centerY - featherWidth * 0.22D,
                        centerZ - depthZ * featherWidth * 0.34D,
                        1, 0.006D, 0.008D, 0.006D, 0.0D);
            }

            for (int feather = 0; feather < 3; feather++) {
                double progress = 0.22D + feather * 0.23D;
                double span = 0.55D + progress * spanLength;
                double sweep = 0.12D + progress * 0.80D;
                double x = rootX + sideX * wingSide * span + backX * sweep;
                double z = rootZ + sideZ * wingSide * span + backZ * sweep;
                double y = baseY + 0.10D + verticalRise * Math.pow(progress, 2.1D) + flap * progress;
                double featherX = x + backX * 0.52D - sideX * wingSide * 0.28D;
                double featherZ = z + backZ * 0.52D - sideZ * wingSide * 0.28D;
                level.sendParticles(WING_DUST, featherX, y - 0.12D, featherZ,
                        1, 0.006D, 0.008D, 0.006D, 0.0D);
            }
        }
    }

    @SubscribeEvent
    public static void onBossDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (isEnhancedIgnis(entity)) {
            LAST_HIT_FRAME.remove(entity.getUUID());
            ACTIVE_WAVES.remove(entity.getUUID());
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
