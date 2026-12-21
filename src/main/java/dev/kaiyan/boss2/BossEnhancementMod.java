package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Cosmetic-only effects for explicitly tagged Netherite Monstrosities.
 * No combat, damage, movement, projectile, or attack behavior is modified.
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
        private EntityEvents() {
        }

        @SubscribeEvent
        public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
            if (event.getLevel().isClientSide()) {
                return;
            }

            Entity entity = event.getEntity();
            if (!isEnhancedNetheriteMonstrosity(entity)) {
                return;
            }

            LOGGER.info("[Boss2] Cosmetic effects enabled for Netherite Monstrosity: {}", entity.getUUID());
        }

        @SubscribeEvent
        public static void onLivingTick(LivingEvent.LivingTickEvent event) {
            LivingEntity entity = event.getEntity();
            if (!(entity.level() instanceof ServerLevel serverLevel)
                    || !isEnhancedNetheriteMonstrosity(entity)) {
                return;
            }

            // Detect the native Slam impact every tick; the aura below remains throttled.
            SlamFlameJetPattern.tick(entity, serverLevel);
            if (entity.tickCount % 5 != 0) {
                return;
            }

            double x = entity.getX();
            double y = entity.getY();
            double z = entity.getZ();
            double width = Math.max(0.5D, entity.getBbWidth());
            double height = Math.max(1.0D, entity.getBbHeight());

            // A faint ember effect while the boss is above half health.
            if (entity.getHealth() > entity.getMaxHealth() * 0.5F) {
                serverLevel.sendParticles(
                        ParticleTypes.FLAME,
                        x, y + height * 0.55D, z,
                        2,
                        width * 0.30D, height * 0.25D, width * 0.30D,
                        0.002D
                );
                return;
            }

            // Blue soul-fire aura below or at 50% health. This is visual only.
            serverLevel.sendParticles(
                    ParticleTypes.SOUL_FIRE_FLAME,
                    x, y + height * 0.50D, z,
                    5,
                    width * 0.48D, height * 0.42D, width * 0.48D,
                    0.012D
            );
            serverLevel.sendParticles(
                    ParticleTypes.END_ROD,
                    x, y + height * 0.72D, z,
                    2,
                    width * 0.34D, height * 0.30D, width * 0.34D,
                    0.004D
            );
        }

        private static boolean isEnhancedNetheriteMonstrosity(Entity entity) {
            String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            return "cataclysm:netherite_monstrosity".equals(entityId)
                    && entity.getTags().contains(ENHANCED_TAG);
        }
    }
}
