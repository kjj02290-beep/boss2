package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.particles.SimpleParticleType;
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
    private static final ResourceLocation AXE_BLADE_ID = new ResourceLocation("cataclysm", "axe_blade");
    private static final DustParticleOptions SLASH_DUST =
            new DustParticleOptions(new Vector3f(0.95F, 0.12F, 0.025F), 1.65F);
    private static final DustParticleOptions WING_DUST =
            new DustParticleOptions(new Vector3f(1.0F, 0.20F, 0.035F), 1.8F);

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
                            createSlashWave(level, boss, phase >= 2);
                        }
                    }
                    break;
                }
            }
        }

        processSlashWaves(level, boss);
    }

    private static void createSlashWave(ServerLevel level, LivingEntity boss, boolean soulFlame) {
        double yaw = Math.toRadians(readBodyYaw(boss)) + Math.PI / 2.0D;
        Vec3 direction = new Vec3(Math.cos(yaw), 0.0D, Math.sin(yaw)).normalize();
        Vec3 origin = new Vec3(boss.getX(), boss.getY() + Math.max(1.1D, boss.getBbHeight() * 0.42D),
                boss.getZ()).add(direction.scale(1.4D));

        float spread = (float) Math.toRadians(11.0D);
        float damage = Math.max(1.0F,
                (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.55D));
        List<SlashWave> waves = ACTIVE_WAVES.computeIfAbsent(
                boss.getUUID(), ignored -> new ArrayList<>());
        for (int lane = -1; lane <= 1; lane++) {
            double angle = lane * spread;
            Vec3 fanDirection = new Vec3(
                    direction.x * Math.cos(angle) - direction.z * Math.sin(angle),
                    0.0D,
                    direction.x * Math.sin(angle) + direction.z * Math.cos(angle)).normalize();
            waves.add(new SlashWave(origin, fanDirection, soulFlame, damage));
        }
    }

    private static void processSlashWaves(ServerLevel level, LivingEntity boss) {
        List<SlashWave> waves = ACTIVE_WAVES.get(boss.getUUID());
        if (waves == null || waves.isEmpty()) {
            return;
        }

        Iterator<SlashWave> iterator = waves.iterator();
        while (iterator.hasNext()) {
            SlashWave wave = iterator.next();
            wave.distance += 1.0D;
            Vec3 center = wave.origin.add(wave.direction.scale(wave.distance));
            Vec3 side = new Vec3(-wave.direction.z, 0.0D, wave.direction.x);

            SimpleParticleType axeBlade = getAxeBladeParticle();
            if (axeBlade != null) {
                level.sendParticles(axeBlade, center.x, center.y, center.z,
                        1, 0.025D, 0.025D, 0.025D, 0.0D);
            }

            // Five-block-wide crescent sweep collision envelope.
            AABB hitBox = new AABB(center.x - 2.5D, center.y - 1.0D, center.z - 2.5D,
                    center.x + 2.5D, center.y + 1.0D, center.z + 2.5D);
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
        double baseY = boss.getY() + boss.getBbHeight() * 0.63D;
        double flutter = Math.sin(boss.tickCount * 0.22D) * 0.18D;

        for (int side : new int[]{-1, 1}) {
            // Preserve the existing outline and fill the interior, not the wing thickness.
            for (int row = 0; row <= 8; row++) {
                double progress = row / 8.0D;
                double lateral = 0.45D + progress * 4.7D;
                double arch = Math.sin(progress * Math.PI) * 2.0D;
                double x = boss.getX() + sideX * lateral * side
                        + backX * (0.35D + progress * 0.75D);
                double z = boss.getZ() + sideZ * lateral * side
                        + backZ * (0.35D + progress * 0.75D);
                double y = baseY + arch + flutter;

                level.sendParticles(WING_DUST, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
                level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, x, y, z,
                        2, 0.035D, 0.045D, 0.035D, 0.006D);

                // Parallel feather rows spread across the inner membrane.
                for (int feather = 1; feather <= 5; feather++) {
                    double f = feather / 5.0D;
                    double fillX = x + sideX * side * f * 0.72D + backX * f * 0.95D;
                    double fillZ = z + sideZ * side * f * 0.72D + backZ * f * 0.95D;
                    double fillY = y + f * (0.16D + progress * 0.18D);
                    level.sendParticles(WING_DUST, fillX, fillY, fillZ,
                            1, 0.006D, 0.006D, 0.006D, 0.0D);
                    if ((row + feather) % 2 == 0) {
                        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME,
                                fillX, fillY, fillZ, 1,
                                0.025D, 0.03D, 0.025D, 0.004D);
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

    private static SimpleParticleType getAxeBladeParticle() {
        try {
            var particle = BuiltInRegistries.PARTICLE_TYPE.get(AXE_BLADE_ID);
            if (particle instanceof SimpleParticleType simple) {
                return simple;
            }
            reportOnce("axe-blade-particle-type", new IllegalStateException(
                    "cataclysm:axe_blade is not registered as a SimpleParticleType"));
        } catch (Throwable throwable) {
            reportOnce("axe-blade-particle-lookup", throwable);
        }
        return null;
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
        private final float damage;
        private final Set<UUID> hitTargets = new HashSet<>();
        private double distance;

        private SlashWave(Vec3 origin, Vec3 direction, boolean soulFlame, float damage) {
            this.origin = origin;
            this.direction = direction;
            this.soulFlame = soulFlame;
            this.damage = damage;
        }
    }
}
