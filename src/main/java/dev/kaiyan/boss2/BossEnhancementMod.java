package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Entry point for the cosmetic-only Cataclysm enhancement project.
 * This foundation only detects explicitly tagged Netherite Monstrosities.
 * Combat behavior is intentionally not modified.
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
            String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();

            if (!"cataclysm:netherite_monstrosity".equals(entityId)) {
                return;
            }

            if (!entity.getTags().contains(ENHANCED_TAG)) {
                return;
            }

            LOGGER.info("[Boss2] Enhanced Netherite Monstrosity recognized: {}", entity.getUUID());
        }
    }
}
