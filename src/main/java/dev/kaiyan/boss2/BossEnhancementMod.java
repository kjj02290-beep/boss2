package dev.kaiyan.boss2;

import com.github.L_Ender.cataclysm.entity.InternalAnimationMonster.IABossMonsters.NewNetherite_Monstrosity.Netherite_Monstrosity_Entity;
import com.github.L_Ender.cataclysm.entity.projectile.Flame_Jet_Entity;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Adds an extra flame-jet sequence to the existing Netherite Monstrosity slam.
 * The original Cataclysm attack animation and behavior remain unchanged.
 */
@Mod(BossEnhancementMod.MOD_ID)
public final class BossEnhancementMod {
    public static final String MOD_ID = "boss2";
    public static final String ENHANCED_TAG = "CataclysmEnhanced";
    private static final Logger LOGGER = LogUtils.getLogger();

    public BossEnhancementMod() {
    }

    @Mod.EventBusSubscriber(modid = MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static final class EntityEvents {
        private static final Map<UUID, SlamSequence> SLAM_SEQUENCES = new ConcurrentHashMap<>();
        private static final Map<UUID, Integer> LAST_SLAM_CYCLE = new ConcurrentHashMap<>();

        private EntityEvents() {
        }

        @SubscribeEvent
        public static void onLivingTick(LivingEvent.LivingTickEvent event) {
            LivingEntity entity = event.getEntity();
            if (!(entity.level() instanceof ServerLevel serverLevel)
                    || !(entity instanceof Netherite_Monstrosity_Entity boss)
                    || !isEnhancedNetheriteMonstrosity(entity)) {
                return;
            }

            // Cataclysm's normal smash is state 3; its impact effect occurs at attack tick 19.
            if (boss.getAttackState() == 3 && boss.attackTicks >= 19) {
                int cycleKey = boss.tickCount - boss.attackTicks;
                Integer previousCycle = LAST_SLAM_CYCLE.putIfAbsent(boss.getUUID(), cycleKey);
                if (previousCycle == null || previousCycle != cycleKey) {
                    LAST_SLAM_CYCLE.put(boss.getUUID(), cycleKey);
                    SLAM_SEQUENCES.put(boss.getUUID(), new SlamSequence());
                    LOGGER.debug("[Boss2] Slam extension started for {}", boss.getUUID());
                }
            }

            tickSlamSequence(serverLevel, boss);

            // Preserve the existing cosmetic aura.
            if (entity.tickCount % 5 != 0) {
                return;
            }

            double x = entity.getX();
            double y = entity.getY();
            double z = entity.getZ();
            double width = Math.max(0.5D, entity.getBbWidth());
            double height = Math.max(1.0D, entity.getBbHeight());

            if (entity.getHealth() > entity.getMaxHealth() * 0.5F) {
                serverLevel.sendParticles(ParticleTypes.FLAME, x, y + height * 0.55D, z,
                        2, width * 0.30D, height * 0.25D, width * 0.30D, 0.002D);
            } else {
                serverLevel.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, x, y + height * 0.50D, z,
                        5, width * 0.48D, height * 0.42D, width * 0.48D, 0.012D);
                serverLevel.sendParticles(ParticleTypes.END_ROD, x, y + height * 0.72D, z,
                        2, width * 0.34D, height * 0.30D, width * 0.34D, 0.004D);
            }
        }

        private static void tickSlamSequence(ServerLevel level, Netherite_Monstrosity_Entity boss) {
            UUID id = boss.getUUID();
            SlamSequence sequence = SLAM_SEQUENCES.get(id);
            if (sequence == null) {
                return;
            }

            int age = sequence.age;

            // Cross: four arms, five blocks outward; one new distance every 10 ticks.
            if (age <= 40 && age % 10 == 0) {
                spawnCrossDistance(level, boss, age / 10 + 1);
            }

            // X: starts one second after the cross has finished, then expands outward.
            if (age >= 60 && age <= 100 && (age - 60) % 10 == 0) {
                spawnDiagonalDistance(level, boss, (age - 60) / 10 + 1);
            }

            sequence.age++;
            if (sequence.age > 100) {
                SLAM_SEQUENCES.remove(id);
            }
        }

        private static void spawnCrossDistance(ServerLevel level, Netherite_Monstrosity_Entity boss, int distance) {
            double baseYaw = Math.toRadians(boss.getYRot());
            for (int arm = 0; arm < 4; arm++) {
                double angle = baseYaw + arm * (Math.PI / 2.0D);
                spawnFlameJetAtOffset(level, boss,
                        Math.sin(angle) * distance,
                        Math.cos(angle) * distance,
                        angle);
            }
        }

        private static void spawnDiagonalDistance(ServerLevel level, Netherite_Monstrosity_Entity boss, int distance) {
            double baseYaw = Math.toRadians(boss.getYRot()) + Math.PI / 4.0D;
            for (int arm = 0; arm < 4; arm++) {
                double angle = baseYaw + arm * (Math.PI / 2.0D);
                spawnFlameJetAtOffset(level, boss,
                        Math.sin(angle) * distance,
                        Math.cos(angle) * distance,
                        angle);
            }
        }

        private static void spawnFlameJetAtOffset(ServerLevel level, Netherite_Monstrosity_Entity boss,
                                                   double offsetX, double offsetZ, double angle) {
            double x = boss.getX() + offsetX;
            double z = boss.getZ() + offsetZ;
            int floorY = findFloor(level, x, boss.getY(), z);
            float damage = (float) Math.max(1.0D, boss.getAttributeValue(Attributes.ATTACK_DAMAGE));

            Flame_Jet_Entity flameJet = new Flame_Jet_Entity(
                    level, x, floorY, z, (float) angle, 0, damage, boss);
            level.addFreshEntity(flameJet);
        }

        private static int findFloor(ServerLevel level, double x, double y, double z) {
            BlockPos.MutableBlockPos cursor = BlockPos.containing(x, y, z).mutable();
            while (cursor.getY() > level.getMinBuildHeight() && level.getBlockState(cursor).isAir()) {
                cursor.move(0, -1, 0);
            }
            return cursor.getY() + 1;
        }

        private static boolean isEnhancedNetheriteMonstrosity(Entity entity) {
            String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            return entity instanceof Netherite_Monstrosity_Entity
                    && "cataclysm:netherite_monstrosity".equals(entityId)
                    && entity.getTags().contains(ENHANCED_TAG);
        }

        @SubscribeEvent
        public static void onDeath(LivingDeathEvent event) {
            clearState(event.getEntity());
        }

        @SubscribeEvent
        public static void onLeaveLevel(EntityLeaveLevelEvent event) {
            clearState(event.getEntity());
        }

        private static void clearState(Entity entity) {
            SLAM_SEQUENCES.remove(entity.getUUID());
            LAST_SLAM_CYCLE.remove(entity.getUUID());
        }

        private static final class SlamSequence {
            private int age;
        }
    }
}
