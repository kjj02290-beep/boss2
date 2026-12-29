package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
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
 * Server-side enhancement layer for the tagged Netherite Monstrosity.
 * All vanilla burning uses Entity#setSecondsOnFire, so the effect is compatible
 * with ordinary fire resistance and fire immunity rules.
 */
@Mod.EventBusSubscriber(modid = BossEnhancementMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NetheriteMonstrosityEnhancement {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final String BOSS_ID = "cataclysm:netherite_monstrosity";
    private static final String ENHANCED_TAG = BossEnhancementMod.ENHANCED_TAG;
    private static final String FLAME_JET_CLASS =
            "com.github.L_Ender.cataclysm.entity.projectile.Flame_Jet_Entity";

    private static final int CRATER_LIFETIME_TICKS = 15 * 20;
    private static final Map<UUID, CraterField> CRATERS = new HashMap<>();
    private static final Map<UUID, Long> CHARGE_SIDE_JETS = new HashMap<>();
    private static final Set<String> REPORTED_ERRORS = new HashSet<>();

    private NetheriteMonstrosityEnhancement() {
    }

    /**
     * Called once per server tick by the main boss event handler.
     */
    public static void tick(ServerLevel level, LivingEntity boss) {
        if (!isEnhancedBoss(boss)) {
            return;
        }

        long gameTime = level.getGameTime();
        removeExpiredJets(gameTime);
        updateCrater(level, boss, gameTime);

        int state = readIntMethod(boss, "getAttackState", 0);
        int attackTick = readIntField(boss, "attackTicks", 0);

        // State 3: the existing forward fissure/shockwave sequence.
        // Every successful player hit from this slam sequence applies 15 seconds of vanilla fire.
        if (state == 3 && attackTick == 19) {
            spawnForwardFissures(level, boss, 6.0D, 0.18F);
        }
        if (state == 3 && (attackTick == 19 || attackTick == 27 || attackTick == 35)) {
            int pulse = attackTick == 19 ? 1 : attackTick == 27 ? 2 : 3;
            spawnShockwave(level, boss, 2.5D + pulse * 1.6D, 0.22F, 15);
        }

        // State 9: preserve the existing eruption shape and keep its crater field active for 15 seconds.
        if (state == 9 && attackTick == 9) {
            createPersistentCrater(level, boss);
        }

        // State 8 is Cataclysm's shoulder-check charge. Add a pair of side flame jets
        // on the same six impact beats as Cataclysm's native charge animation.
        if (state == 8 && isChargeJetFrame(attackTick)) {
            spawnChargeSideJets(level, boss, gameTime);
        }
    }

    private static boolean isChargeJetFrame(int attackTick) {
        return attackTick == 22 || attackTick == 27 || attackTick == 32
                || attackTick == 37 || attackTick == 42 || attackTick == 47;
    }

    private static void spawnForwardFissures(ServerLevel level, LivingEntity boss,
                                             double length, float damageScale) {
        double yaw = Math.toRadians(readBodyYaw(boss)) + Math.PI / 2.0D;
        Set<UUID> damagedTargets = new HashSet<>();

        for (int branch = -1; branch <= 1; branch++) {
            double angle = yaw + Math.toRadians(branch * 24.0D);
            double dx = Math.cos(angle);
            double dz = Math.sin(angle);

            for (int step = 1; step <= 8; step++) {
                double distance = length * step / 8.0D;
                double x = boss.getX() + dx * distance;
                double z = boss.getZ() + dz * distance;

                level.sendParticles(ParticleTypes.LAVA,
                        x, boss.getY() + 0.12D, z, 3, 0.18D, 0.04D, 0.18D, 0.0D);
                level.sendParticles(ParticleTypes.FLAME,
                        x, boss.getY() + 0.15D, z, 2, 0.12D, 0.03D, 0.12D, 0.005D);

                damagePoint(level, boss, x, boss.getY(), z, 0.85D,
                        damageScale, 15, damagedTargets);
            }
        }
    }

    private static void spawnShockwave(ServerLevel level, LivingEntity boss,
                                       double radius, float damageScale, int fireSeconds) {
        int points = Math.max(24, (int) (radius * 12.0D));
        for (int i = 0; i < points; i++) {
            double angle = Math.PI * 2.0D * i / points;
            double x = boss.getX() + Math.cos(angle) * radius;
            double z = boss.getZ() + Math.sin(angle) * radius;

            level.sendParticles(ParticleTypes.FLAME,
                    x, boss.getY() + 0.12D, z, 2, 0.12D, 0.05D, 0.12D, 0.005D);
            level.sendParticles(ParticleTypes.LAVA,
                    x, boss.getY() + 0.18D, z, 1, 0.08D, 0.03D, 0.08D, 0.0D);
        }

        damageRing(level, boss, radius, 1.15D, damageScale, fireSeconds);
    }

    private static void createPersistentCrater(ServerLevel level, LivingEntity boss) {
        List<CraterPoint> points = new ArrayList<>(64);

        for (int i = 0; i < 64; i++) {
            double angle = Math.PI * 2.0D * i / 64.0D;
            double distance = 2.0D + (i % 4) * 1.35D;
            double x = boss.getX() + Math.cos(angle) * distance;
            double z = boss.getZ() + Math.sin(angle) * distance;
            double groundY = level.getHeight(
                    Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    BlockPos.containing(x, boss.getY(), z).getX(),
                    BlockPos.containing(x, boss.getY(), z).getZ());

            points.add(new CraterPoint(x, groundY, z));

            // Keep the established eruption appearance at the moment it forms.
            level.sendParticles(ParticleTypes.LAVA,
                    x, groundY + 0.25D, z, 4, 0.22D, 0.18D, 0.22D, 0.0D);
            level.sendParticles(ParticleTypes.FLAME,
                    x, groundY + 0.35D, z, 5, 0.28D, 0.16D, 0.28D, 0.015D);
            level.sendParticles(ParticleTypes.SMOKE,
                    x, groundY + 0.65D, z, 2, 0.18D, 0.25D, 0.18D, 0.01D);
        }

        long now = level.getGameTime();
        CRATERS.put(boss.getUUID(), new CraterField(now, now + CRATER_LIFETIME_TICKS, points));

        // Keep the original eruption's immediate damage area and add the requested 3-second burn on hit.
        damageRing(level, boss, 8.0D, 2.0D, 0.45F, 3);
    }

    private static void updateCrater(ServerLevel level, LivingEntity boss, long gameTime) {
        CraterField field = CRATERS.get(boss.getUUID());
        if (field == null) {
            return;
        }
        if (gameTime >= field.expiresAt) {
            CRATERS.remove(boss.getUUID());
            return;
        }

        Set<UUID> playersInsideNow = new HashSet<>();
        for (Player player : level.players()) {
            if (!player.isAlive() || player.isSpectator()) {
                continue;
            }

            boolean inside = isInsideCrater(player, field.points);
            if (!inside) {
                continue;
            }

            UUID playerId = player.getUUID();
            playersInsideNow.add(playerId);
            if (!field.playersInside.contains(playerId)) {
                player.setSecondsOnFire(3);
            }
        }

        field.playersInside.retainAll(playersInsideNow);
        field.playersInside.addAll(playersInsideNow);

        // Low-frequency ground particles make the crater visibly persist without placing or changing blocks.
        if ((gameTime - field.createdAt) % 10L == 0L) {
            for (CraterPoint point : field.points) {
                level.sendParticles(ParticleTypes.FLAME,
                        point.x, point.y + 0.10D, point.z, 1, 0.08D, 0.02D, 0.08D, 0.0D);
                level.sendParticles(ParticleTypes.SMOKE,
                        point.x, point.y + 0.15D, point.z, 1, 0.06D, 0.02D, 0.06D, 0.0D);
            }
        }
    }

    private static boolean isInsideCrater(Player player, List<CraterPoint> points) {
        AABB bounds = player.getBoundingBox();
        for (CraterPoint point : points) {
            if (bounds.maxY < point.y - 0.35D || bounds.minY > point.y + 2.5D) {
                continue;
            }
            double dx = player.getX() - point.x;
            double dz = player.getZ() - point.z;
            if (dx * dx + dz * dz <= 0.85D * 0.85D) {
                return true;
            }
        }
        return false;
    }

    private static void spawnChargeSideJets(ServerLevel level, LivingEntity boss, long gameTime) {
        double bodyYaw = Math.toRadians(readBodyYaw(boss));
        double forwardYaw = bodyYaw + Math.PI / 2.0D;
        double sideX = Math.cos(bodyYaw);
        double sideZ = Math.sin(bodyYaw);
        double forwardX = Math.cos(forwardYaw);
        double forwardZ = Math.sin(forwardYaw);
        double damage = readFlameJetDamage(boss);

        // The ±3.4 lateral placement mirrors Cataclysm's own paired CircleFlameJet offsets.
        for (int side : new int[]{-1, 1}) {
            double x = boss.getX() - 0.3D * forwardX + sideX * 3.4D * side;
            double z = boss.getZ() - 0.3D * forwardZ + sideZ * 3.4D * side;
            int blockX = BlockPos.containing(x, boss.getY(), z).getX();
            int blockZ = BlockPos.containing(x, boss.getY(), z).getZ();
            double groundY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);

            spawnFlameJet(level, boss, x, groundY, z, (float) forwardYaw, damage, gameTime);
        }
    }

    private static void spawnFlameJet(ServerLevel level, LivingEntity boss,
                                      double x, double y, double z,
                                      float rotation, double damage, long gameTime) {
        try {
            Class<?> jetClass = Class.forName(FLAME_JET_CLASS);
            Constructor<?> constructor = jetClass.getConstructor(
                    Level.class, double.class, double.class, double.class,
                    float.class, int.class, float.class, LivingEntity.class);

            Object instance = constructor.newInstance(
                    level, x, y, z, rotation, 0, (float) damage, boss);

            if (instance instanceof Entity jet && level.addFreshEntity(jet)) {
                // Keep an explicit hit hook for these charge-created jets.
                CHARGE_SIDE_JETS.put(jet.getUUID(), gameTime + 80L);
            }
        } catch (Throwable throwable) {
            reportOnce("spawn-charge-flame-jet", throwable);
        }
    }

    private static double readFlameJetDamage(LivingEntity boss) {
        try {
            Class<?> configClass = Class.forName(
                    "com.github.L_Ender.cataclysm.config.CMCommonConfig$NetheriteMonstrosity");
            Field field = configClass.getField("FlameJetDamage");
            Object value = field.get(null);
            if (value instanceof Number number) {
                return number.doubleValue();
            }
        } catch (Throwable throwable) {
            reportOnce("read-flame-jet-damage", throwable);
        }
        return Math.max(1.0D, boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.4D);
    }

    private static void damagePoint(ServerLevel level, LivingEntity boss,
                                    double x, double y, double z,
                                    double radius, float damageScale, int fireSeconds,
                                    Set<UUID> damagedTargets) {
        AABB area = new AABB(
                x - radius, y - 1.0D, z - radius,
                x + radius, y + 2.5D, z + radius);
        float damage = (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * damageScale);

        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area)) {
            if (target == boss || !target.isAlive() || boss.isAlliedTo(target)
                    || !damagedTargets.add(target.getUUID())) {
                continue;
            }
            if (target.hurt(boss.damageSources().mobAttack(boss), damage)
                    && target instanceof Player player && fireSeconds > 0) {
                player.setSecondsOnFire(fireSeconds);
            }
        }
    }

    private static void damageRing(ServerLevel level, LivingEntity boss,
                                   double radius, double thickness, float damageScale, int fireSeconds) {
        AABB area = boss.getBoundingBox().inflate(radius + thickness, 2.0D, radius + thickness);
        float damage = (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * damageScale);
        double inner = Math.max(0.0D, radius - thickness);

        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area)) {
            if (target == boss || !target.isAlive() || boss.isAlliedTo(target)) {
                continue;
            }
            double distance = Math.sqrt(target.distanceToSqr(boss));
            if (distance >= inner && distance <= radius + thickness
                    && target.hurt(boss.damageSources().mobAttack(boss), damage)
                    && target instanceof Player player && fireSeconds > 0) {
                player.setSecondsOnFire(fireSeconds);
            }
        }
    }

    @SubscribeEvent
    public static void onLivingDamage(LivingDamageEvent event) {
        Entity direct = event.getSource().getDirectEntity();
        Entity attacker = event.getSource().getEntity();
        if (direct == null || !(attacker instanceof LivingEntity boss)
                || !isEnhancedBoss(boss)) {
            return;
        }

        Long expiry = CHARGE_SIDE_JETS.get(direct.getUUID());
        if (expiry != null && boss.level().getGameTime() <= expiry) {
            event.getEntity().setSecondsOnFire(5);
        }
    }

    @SubscribeEvent
    public static void onBossDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (isEnhancedBoss(entity)) {
            CRATERS.remove(entity.getUUID());
        }
    }

    private static void removeExpiredJets(long gameTime) {
        Iterator<Map.Entry<UUID, Long>> iterator = CHARGE_SIDE_JETS.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getValue() < gameTime) {
                iterator.remove();
            }
        }
    }

    private static boolean isEnhancedBoss(Entity entity) {
        if (entity == null || !entity.getTags().contains(ENHANCED_TAG)) {
            return false;
        }
        var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return key != null && BOSS_ID.equals(key.toString());
    }

    private static int readIntMethod(Object object, String methodName, int fallback) {
        try {
            Method method = object.getClass().getMethod(methodName);
            method.setAccessible(true);
            Object value = method.invoke(object);
            return value instanceof Number number ? number.intValue() : fallback;
        } catch (Throwable throwable) {
            reportOnce("read-method-" + methodName, throwable);
            return fallback;
        }
    }

    private static int readIntField(Object object, String fieldName, int fallback) {
        Object value = readField(object, fieldName);
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static double readBodyYaw(LivingEntity boss) {
        Object value = readField(boss, "yBodyRot");
        return value instanceof Number number ? number.doubleValue() : boss.getYRot();
    }

    private static Object readField(Object object, String fieldName) {
        Class<?> type = object.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field.get(object);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            } catch (Throwable throwable) {
                reportOnce("read-field-" + fieldName, throwable);
                return null;
            }
        }
        return null;
    }

    private static void reportOnce(String key, Throwable throwable) {
        if (REPORTED_ERRORS.add(key)) {
            LOGGER.error("Netherite Monstrosity enhancement could not complete step: " + key, throwable);
        }
    }

    private static final class CraterField {
        private final long createdAt;
        private final long expiresAt;
        private final List<CraterPoint> points;
        private final Set<UUID> playersInside = new HashSet<>();

        private CraterField(long createdAt, long expiresAt, List<CraterPoint> points) {
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            this.points = points;
        }
    }

    private static final class CraterPoint {
        private final double x;
        private final double y;
        private final double z;

        private CraterPoint(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }
}
