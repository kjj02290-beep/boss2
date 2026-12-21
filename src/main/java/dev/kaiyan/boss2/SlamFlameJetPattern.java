package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Adds a cross-shaped sequence of Cataclysm Flame Jet entities after
 * the Netherite Monstrosity's native slam impact.
 *
 * The native slam is not replaced or cancelled.
 */
@Mod.EventBusSubscriber(modid = BossEnhancementMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SlamFlameJetPattern {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String BOSS_ID = "cataclysm:netherite_monstrosity";
    private static final String ENHANCED_TAG = "CataclysmEnhanced";
    private static final String FLAME_JET_CLASS =
            "com.github.L_Ender.cataclysm.entity.projectile.Flame_Jet_Entity";

    private static final int SLAM_ATTACK_STATE = 3;
    private static final int SLAM_IMPACT_TICK = 19;
    private static final int STEPS = 8;
    private static final int STEP_INTERVAL_TICKS = 10;
    private static final double FIRST_DISTANCE = 2.0D;
    private static final double DISTANCE_STEP = 1.5D;

    private static final Map<UUID, Sequence> ACTIVE = new ConcurrentHashMap<>();
    private static volatile Constructor<?> flameJetConstructor;
    private static final AtomicBoolean REFLECTION_ERROR_LOGGED = new AtomicBoolean(false);

    private SlamFlameJetPattern() {
    }

    public static void tick(LivingEntity boss, ServerLevel level) {
        if (!isEnhancedNetheriteMonstrosity(boss) || boss.isDeadOrDying()) {
            ACTIVE.remove(boss.getUUID());
            return;
        }

        Integer attackState = readAttackState(boss);
        Integer attackTicks = readAttackTicks(boss);
        if (attackState == null || attackTicks == null) {
            return;
        }

        UUID id = boss.getUUID();
        if (attackState == SLAM_ATTACK_STATE && attackTicks == SLAM_IMPACT_TICK) {
            ACTIVE.putIfAbsent(id, new Sequence(level.getGameTime()));
        }

        Sequence sequence = ACTIVE.get(id);
        if (sequence == null || level.getGameTime() < sequence.nextSpawnGameTime) {
            return;
        }

        spawnCrossStep(level, boss, sequence.step);
        sequence.step++;

        if (sequence.step >= STEPS) {
            ACTIVE.remove(id, sequence);
        } else {
            sequence.nextSpawnGameTime = level.getGameTime() + STEP_INTERVAL_TICKS;
        }
    }

    private static boolean isEnhancedNetheriteMonstrosity(Entity entity) {
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        return BOSS_ID.equals(id) && entity.getTags().contains(ENHANCED_TAG);
    }

    private static Integer readAttackState(LivingEntity boss) {
        try {
            Method method = boss.getClass().getMethod("getAttackState");
            Object value = method.invoke(boss);
            return value instanceof Number number ? number.intValue() : null;
        } catch (ReflectiveOperationException error) {
            logReflectionError("Could not read Cataclysm attack state.", error);
            return null;
        }
    }

    private static Integer readAttackTicks(LivingEntity boss) {
        Class<?> type = boss.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField("attackTicks");
                field.setAccessible(true);
                Object value = field.get(boss);
                return value instanceof Number number ? number.intValue() : null;
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            } catch (ReflectiveOperationException | RuntimeException error) {
                logReflectionError("Could not read Cataclysm attackTicks.", error);
                return null;
            }
        }
        logReflectionError("Cataclysm attackTicks field was not found.", null);
        return null;
    }

    private static void spawnCrossStep(ServerLevel level, LivingEntity boss, int step) {
        double yaw = Math.toRadians(boss.getYRot());
        double forwardX = -Math.sin(yaw);
        double forwardZ = Math.cos(yaw);
        double rightX = Math.cos(yaw);
        double rightZ = Math.sin(yaw);
        double distance = FIRST_DISTANCE + DISTANCE_STEP * step;
        float damage = (float) boss.getAttributeValue(Attributes.ATTACK_DAMAGE);

        double[][] directions = {
                {forwardX, forwardZ},
                {rightX, rightZ},
                {-forwardX, -forwardZ},
                {-rightX, -rightZ}
        };

        for (double[] direction : directions) {
            double x = boss.getX() + direction[0] * distance;
            double z = boss.getZ() + direction[1] * distance;
            double y = findGroundY(level, x, z, boss.getY());
            if (Double.isNaN(y)) {
                continue;
            }

            float rotation = (float) Math.atan2(direction[0], direction[1]);
            createFlameJet(level, boss, x, y, z, rotation, damage);
        }
    }

    /**
     * Finds the first solid floor beneath the requested point, matching
     * Cataclysm's own Flame Jet placement approach.
     */
    private static double findGroundY(ServerLevel level, double x, double z, double bossY) {
        BlockPos pos = BlockPos.containing(x, bossY + 2.0D, z);
        int minY = (int) Math.floor(bossY - 2.0D) - 1;

        while (pos.getY() >= minY) {
            if (!level.hasChunkAt(pos)) {
                return Double.NaN;
            }

            BlockPos below = pos.below();
            BlockState support = level.getBlockState(below);
            if (support.isFaceSturdy(level, below, Direction.UP)) {
                double topOffset = 0.0D;
                BlockState current = level.getBlockState(pos);
                VoxelShape shape = current.getCollisionShape(level, pos);
                if (!shape.isEmpty()) {
                    topOffset = shape.max(Direction.Axis.Y);
                }
                return pos.getY() + topOffset;
            }
            pos = below;
        }

        return Double.NaN;
    }

    private static void createFlameJet(
            ServerLevel level,
            LivingEntity boss,
            double x,
            double y,
            double z,
            float rotation,
            float damage
    ) {
        try {
            Constructor<?> constructor = getFlameJetConstructor();
            Object instance = constructor.newInstance(
                    level, x, y, z, rotation, 0, damage, boss
            );
            if (instance instanceof Entity flameJet) {
                level.addFreshEntity(flameJet);
            }
        } catch (ReflectiveOperationException | RuntimeException error) {
            logReflectionError("Could not create Cataclysm Flame Jet entity.", error);
        }
    }

    private static Constructor<?> getFlameJetConstructor() throws ReflectiveOperationException {
        Constructor<?> cached = flameJetConstructor;
        if (cached != null) {
            return cached;
        }

        Class<?> type = Class.forName(FLAME_JET_CLASS);
        Constructor<?> resolved = type.getConstructor(
                net.minecraft.world.level.Level.class,
                double.class,
                double.class,
                double.class,
                float.class,
                int.class,
                float.class,
                LivingEntity.class
        );
        flameJetConstructor = resolved;
        return resolved;
    }

    private static void logReflectionError(String message, Throwable error) {
        if (REFLECTION_ERROR_LOGGED.compareAndSet(false, true)) {
            if (error == null) {
                LOGGER.error("[Boss2] {}", message);
            } else {
                LOGGER.error("[Boss2] {}", message, error);
            }
        }
    }

    @SubscribeEvent
    public static void onBossDeath(LivingDeathEvent event) {
        ACTIVE.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        ACTIVE.remove(event.getEntity().getUUID());
    }

    private static final class Sequence {
        private int step;
        private long nextSpawnGameTime;

        private Sequence(long firstSpawnTime) {
            this.nextSpawnGameTime = firstSpawnTime;
        }
    }
}
