package dev.kaiyan.boss2;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

@Mod(BossEnhancementMod.MOD_ID)
public final class BossEnhancementMod {
    public static final String MOD_ID = "boss2";
    public static final String ENHANCED_TAG = "CataclysmEnhanced";
    private static final String MALEDICTUS = "cataclysm:maledictus";
    private static final String SCYLLA = "cataclysm:scylla";
    private static final DustParticleOptions RAGE_DUST =
            new DustParticleOptions(new Vector3f(0.95F, 0.025F, 0.015F), 1.45F);
    private static final Map<Class<?>, Method> RAGE_METHODS = new ConcurrentHashMap<>();

    public BossEnhancementMod() {}

    @Mod.EventBusSubscriber(modid = MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static final class Events {
        private Events() {}

        @SubscribeEvent
        public static void onLivingTick(LivingEvent.LivingTickEvent event) {
            LivingEntity boss = event.getEntity();
            if (!(boss.level() instanceof ServerLevel level) || !isEnhanced(boss, MALEDICTUS)) return;
            int rage = rage(boss);
            if (rage < 5 || boss.tickCount % 2 != 0) return;
            drawRageAura(level, boss);
        }

        @SubscribeEvent
        public static void onLivingHurt(LivingHurtEvent event) {
            Entity attacker = event.getSource().getEntity();
            if (attacker instanceof LivingEntity living && isEnhanced(living, MALEDICTUS)) {
                int stacks = rage(living);
                if (stacks > 0) {
                    // Cataclysm's base DMG() already applies 20% per stack.
                    // Scale that result to the requested 30% per stack without double-counting.
                    float current = 1.0F + 0.20F * stacks;
                    float desired = 1.0F + 0.30F * stacks;
                    event.setAmount(event.getAmount() * desired / current);
                }
            }
        }

        private static void drawRageAura(ServerLevel level, LivingEntity boss) {
            double radius = Math.max(1.0D, boss.getBbWidth() * 0.62D);
            double centerY = boss.getY() + boss.getBbHeight() * 0.52D;
            double tilt = Math.toRadians(42.0D + (boss.tickCount % 120) * 3.0D);
            for (int i = 0; i < 36; i++) {
                double a = Math.PI * 2.0D * i / 36.0D + boss.tickCount * 0.035D;
                double x = Math.cos(a) * radius;
                double z = Math.sin(a) * radius;
                level.sendParticles(RAGE_DUST, boss.getX() + x, centerY, boss.getZ() + z,
                        1, 0, 0, 0, 0);
                double y1 = Math.sin(a) * radius;
                double z1 = Math.cos(a) * radius;
                double y2 = Math.sin(a + tilt) * radius;
                double x2 = Math.cos(a + tilt) * radius;
                level.sendParticles(RAGE_DUST, boss.getX(), centerY + y1, boss.getZ() + z1,
                        1, 0, 0, 0, 0);
                level.sendParticles(RAGE_DUST, boss.getX() + x2, centerY + y2, boss.getZ(),
                        1, 0, 0, 0, 0);
            }
        }

        private static boolean isEnhanced(Entity entity, String id) {
            return entity.getTags().contains(ENHANCED_TAG)
                    && id.equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
        }

        private static int rage(LivingEntity entity) {
            Method method = RAGE_METHODS.computeIfAbsent(entity.getClass(), type -> {
                try {
                    Method found = type.getMethod("getRageMeter");
                    found.setAccessible(true);
                    return found;
                } catch (ReflectiveOperationException ignored) {
                    return null;
                }
            });
            if (method == null) return 0;
            try {
                return Math.max(0, Math.min(5, ((Number) method.invoke(entity)).intValue()));
            } catch (ReflectiveOperationException ignored) {
                return 0;
            }
        }
    }
}
