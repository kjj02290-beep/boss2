package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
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
    private static final DustParticleOptions SLASH_DUST =
            new DustParticleOptions(new Vector3f(1.0F, 0.08F, 0.025F), 1.8F);
    private static final DustParticleOptions BLUE_SLASH_DUST =
            new DustParticleOptions(new Vector3f(0.12F, 0.55F, 1.0F), 1.8F);
    private static final DustParticleOptions WING_DUST =
            new DustParticleOptions(new Vector3f(0.12F, 0.55F, 1.0F), 1.8F);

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

        if (phase >= 2 && boss.tickCount % 2 == 0) {
            drawPhaseThreeWings(level, boss);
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
        double baseY = boss.getY() + boss.getBbHeight() * 0.66D;
        double flap = Math.sin(boss.tickCount * 0.24D);
        double fold = Math.cos(boss.tickCount * 0.24D) * 0.22D;

        for (int wingSide : new int[]{-1, 1}) {
            // Broad fan-shaped wing surface, attached to the shoulders and swept behind Ignis.
            for (int spanStep = 0; spanStep <= 14; spanStep++) {
                double progress = spanStep / 14.0D;
                // Match Maledictus: render only the outer marked membrane section.
                double span = 2.1875D + progress * 2.9375D;
                double sweep = 0.35D + progress * 1.45D;
                double outerLift = Math.sin(progress * Math.PI) * 1.45D;
                double wingAngle = fold * wingSide * progress;
                double outwardX = sideX * wingSide * Math.cos(wingAngle) + backX * Math.sin(wingAngle);
                double outwardZ = sideZ * wingSide * Math.cos(wingAngle) + backZ * Math.sin(wingAngle);
                double depthX = backX * Math.cos(wingAngle) - sideX * wingSide * Math.sin(wingAngle);
                double depthZ = backZ * Math.cos(wingAngle) - sideZ * wingSide * Math.sin(wingAngle);
                double rootX = boss.getX() + sideX * wingSide * 0.42D + backX * 0.25D;
                double rootZ = boss.getZ() + sideZ * wingSide * 0.42D + backZ * 0.25D;
                double centerX = rootX + outwardX * span + depthX * sweep;
                double centerZ = rootZ + outwardZ * span + depthZ * sweep;
                double centerY = baseY + outerLift + flap * (0.12D + progress * 0.24D);

                // Feather ribs fill the inner membrane instead of adding thickness to the outline.
                for (int feather = 3; feather <= 9; feather++) {
                    double across = feather / 12.0D;
                    double featherReach = across * (0.65D + progress * 1.15D);
                    double featherSweep = across * (0.35D + progress * 0.55D);
                    double x = centerX + outwardX * featherReach + depthX * featherSweep;
                    double z = centerZ + outwardZ * featherReach + depthZ * featherSweep;
                    double y = centerY + across * (0.12D + progress * 0.18D);

                    level.sendParticles(WING_DUST, x, y, z,
                            1, 0.004D, 0.004D, 0.004D, 0.0D);
                    if (feather == 3 || feather == 9 || (spanStep + feather) % 3 == 0) {
                        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME,
                                x, y, z, 1, 0.018D, 0.025D, 0.018D, 0.003D);
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public static void onBossDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (isEnhancedIgnis(entity)) {
            LAST_HIT_FRAME.remove(entity.getUUID());
            ACTIVE_WAVES.remove(entity.getUUID());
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
