package dev.kaiyan.boss2;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Mod.EventBusSubscriber(modid = BossEnhancementMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class BossEnhancementEvents {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String BOSS_ID = "cataclysm:netherite_monstrosity";
    private static final String LAVA_BOMB_ID = "cataclysm:lava_bomb";
    private static final String FLARE_BOMB_ID = "cataclysm:flare_bomb";
    private static final String FLAME_JET_CLASS =
            "com.github.L_Ender.cataclysm.entity.projectile.Flame_Jet_Entity";
    private static final String CRYSTAL_TAG = "Boss2LavaCrystal";
    private static final String CRYSTAL_HP = "Boss2CrystalHealth";
    private static final String BOSS_UUID = "Boss2Owner";
    private static final String BOMB_UUID = "Boss2Bomb";
    private static final Random RANDOM = new Random();

    private static final Map<UUID, SlamWave> SLAM_WAVES = new ConcurrentHashMap<>();
    private static final Map<UUID, GroundPillars> GROUND_PILLARS = new ConcurrentHashMap<>();
    private static final Map<String, Method> METHODS = new ConcurrentHashMap<>();
    private static volatile Field attackTicksField;

    private BossEnhancementEvents() {}

    private static final class SlamWave {
        int age;
        final Vec3 origin;
        final float yaw;
        SlamWave(LivingEntity boss) {
            origin = boss.position();
            yaw = boss.getYRot();
        }
    }

    private static final class GroundPillars {
        int age;
        final List<Vec3> points = new ArrayList<>();
        GroundPillars(ServerLevel level, LivingEntity boss) {
            Vec3 forward = Vec3.directionFromRotation(0, boss.getYRot()).normalize();
            for (int i = 0; i < 5; i++) {
                double angle = (RANDOM.nextDouble() - 0.5D) * (0.6D * Math.PI);
                double distance = 4.0D + RANDOM.nextDouble() * 11.0D;
                Vec3 direction = forward.yRot((float) angle);
                points.add(boss.position().add(direction.scale(distance)));
            }
        }
    }

    @SubscribeEvent
    public static void onBossTick(LivingEvent.LivingTickEvent event) {
        LivingEntity boss = event.getEntity();
        if (!(boss.level() instanceof ServerLevel level) || !isEnhancedBoss(boss)) return;
        if (!boss.isAlive()) {
            cleanupBoss(level, boss);
            return;
        }

        int state = readAttackState(boss);
        int attackTick = readAttackTick(boss);
        CompoundTag data = boss.getPersistentData();
        int previousState = data.getInt("Boss2PreviousState");
        int previousTick = data.getInt("Boss2PreviousAttackTick");

        // Existing Cataclysm slam: state 3, impact frame 19.
        if (state == 3 && attackTick == 19 && !(previousState == 3 && previousTick == 19)) {
            SLAM_WAVES.put(boss.getUUID(), new SlamWave(boss));
        }

        // Existing shoulder charge: state 8. A stationary 3-2-1-boss-1-2-3 row
        // is left behind every half-second while the original charge is active.
        if (state == 8 && attackTick > 19 && attackTick < 49 && attackTick % 10 == 0) {
            spawnChargeTrail(level, boss);
        }

        // Existing ground stomp: state 9, first impact frame 31.
        if (state == 9 && attackTick == 31 && !(previousState == 9 && previousTick == 31)) {
            GROUND_PILLARS.put(boss.getUUID(), new GroundPillars(level, boss));
        }

        // Existing successful lava absorption: state 7, first absorption pulse at frame 24.
        if (state == 7 && attackTick == 24 && !(previousState == 7 && previousTick == 24)) {
            data.putLong("Boss2BlueAuraUntil", boss.tickCount + 600L);
            boss.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 600, 2, false, true, true));
        }

        tickSlamWave(level, boss);
        tickGroundPillars(level, boss);
        tickBlueAura(level, boss);
        attachCrystalsToLava(level, boss);

        data.putInt("Boss2PreviousState", state);
        data.putInt("Boss2PreviousAttackTick", attackTick);
    }

    private static void tickSlamWave(ServerLevel level, LivingEntity boss) {
        SlamWave wave = SLAM_WAVES.get(boss.getUUID());
        if (wave == null) return;
        wave.age++;

        if (wave.age <= 50 && wave.age % 10 == 0) {
            int distance = wave.age / 10;
            spawnCrossStep(level, boss, wave.origin, wave.yaw, distance, false);
        } else if (wave.age >= 70 && wave.age <= 110 && (wave.age - 70) % 10 == 0) {
            int distance = (wave.age - 70) / 10 + 1;
            spawnCrossStep(level, boss, wave.origin, wave.yaw, distance, true);
        }

        if (wave.age >= 112) SLAM_WAVES.remove(boss.getUUID());
    }

    private static void spawnCrossStep(ServerLevel level, LivingEntity boss, Vec3 origin,
                                       float yaw, int distance, boolean diagonal) {
        Vec3 forward = Vec3.directionFromRotation(0, yaw).normalize();
        Vec3 side = new Vec3(-forward.z, 0, forward.x);
        if (diagonal) {
            forward = forward.add(side).normalize();
            side = new Vec3(-forward.z, 0, forward.x);
        }
        spawnFlameJet(level, boss, origin.add(forward.scale(distance)), yaw);
        spawnFlameJet(level, boss, origin.add(forward.scale(-distance)), yaw);
        spawnFlameJet(level, boss, origin.add(side.scale(distance)), yaw + 90);
        spawnFlameJet(level, boss, origin.add(side.scale(-distance)), yaw - 90);
    }

    private static void spawnChargeTrail(ServerLevel level, LivingEntity boss) {
        Vec3 forward = Vec3.directionFromRotation(0, boss.getYRot()).normalize();
        Vec3 side = new Vec3(-forward.z, 0, forward.x);
        // Fixed positions: the pillars do not follow the boss after spawning.
        for (int offset = -3; offset <= 3; offset++) {
            if (offset == 0) continue;
            spawnFlameJet(level, boss, boss.position().add(side.scale(offset)), boss.getYRot());
        }
    }

    private static void tickGroundPillars(ServerLevel level, LivingEntity boss) {
        GroundPillars task = GROUND_PILLARS.get(boss.getUUID());
        if (task == null) return;
        if (task.age % 20 == 0) {
            for (Vec3 point : task.points) spawnFlameJet(level, boss, point, boss.getYRot());
        }
        task.age++;
        if (task.age >= 300) GROUND_PILLARS.remove(boss.getUUID());
    }

    private static void tickBlueAura(ServerLevel level, LivingEntity boss) {
        long until = boss.getPersistentData().getLong("Boss2BlueAuraUntil");
        if (until <= boss.tickCount || boss.tickCount % 5 != 0) return;
        double width = Math.max(1.0D, boss.getBbWidth());
        double height = Math.max(1.0D, boss.getBbHeight());
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, boss.getX(), boss.getY() + height * 0.5D,
                boss.getZ(), 8, width * 0.45D, height * 0.4D, width * 0.45D, 0.012D);
        level.sendParticles(ParticleTypes.END_ROD, boss.getX(), boss.getY() + height * 0.7D,
                boss.getZ(), 3, width * 0.35D, height * 0.3D, width * 0.35D, 0.006D);
    }

    private static void spawnFlameJet(ServerLevel level, LivingEntity boss, Vec3 point, float yaw) {
        try {
            Class<?> jetClass = Class.forName(FLAME_JET_CLASS);
            Constructor<?> constructor = jetClass.getConstructor(
                    Level.class, double.class, double.class, double.class,
                    float.class, int.class, float.class, LivingEntity.class);
            BlockPos surface = findSurface(level, point.x, point.z, point.y);
            if (surface == null) return;
            float damage = (float) Math.max(4.0D, boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.28D);
            Object instance = constructor.newInstance(level, point.x, surface.getY(), point.z,
                    (float) Math.toRadians(yaw), 0, damage, boss);
            if (instance instanceof Entity jet) level.addFreshEntity(jet);
        } catch (ReflectiveOperationException error) {
            if (boss.tickCount % 100 == 0) {
                LOGGER.warn("[Boss2] Could not create Cataclysm flame jet.", error);
            }
        }
    }

    private static BlockPos findSurface(ServerLevel level, double x, double z, double referenceY) {
        int blockX = (int) Math.floor(x);
        int blockZ = (int) Math.floor(z);
        int startY = Math.min(level.getMaxBuildHeight() - 2, (int) Math.floor(referenceY + 5));
        int minY = Math.max(level.getMinBuildHeight() + 1, (int) Math.floor(referenceY - 12));
        for (int y = startY; y >= minY; y--) {
            BlockPos floor = new BlockPos(blockX, y, blockZ);
            BlockPos air = floor.above();
            if (level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                    && level.getBlockState(air).isAir()) {
                return air;
            }
        }
        return null;
    }

    private static void attachCrystalsToLava(ServerLevel level, LivingEntity boss) {
        AABB search = boss.getBoundingBox().inflate(72.0D);
        for (Entity entity : level.getEntities(boss, search,
                e -> LAVA_BOMB_ID.equals(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString()))) {
            if (!(entity instanceof Projectile projectile) || projectile.getOwner() != boss) continue;
            CompoundTag bombData = entity.getPersistentData();
            if (readBoolean(entity, "getGround") && !bombData.getBoolean("Boss2CrystalCreated")) {
                BlockPos lavaPos = readBlockPos(entity, "getLavaPos");
                if (lavaPos == null || !level.getBlockState(lavaPos).is(Blocks.LAVA)) continue;
                ArmorStand crystal = spawnCrystal(level, boss, entity, lavaPos);
                if (crystal != null) {
                    bombData.putBoolean("Boss2CrystalCreated", true);
                    invokeInt(entity, "setMaxLavaTime", 999999);
                }
            }
        }
    }

    private static ArmorStand spawnCrystal(ServerLevel level, LivingEntity boss, Entity bomb, BlockPos lavaPos) {
        ArmorStand crystal = EntityType.ARMOR_STAND.create(level);
        if (crystal == null) return null;
        crystal.moveTo(lavaPos.getX() + 0.5D, lavaPos.getY() + 0.05D, lavaPos.getZ() + 0.5D,
                boss.getRandom().nextFloat() * 360.0F, 0.0F);
        crystal.setInvisible(true);
        crystal.setNoGravity(true);
        crystal.setNoBasePlate(true);
        crystal.setShowArms(false);
        crystal.setBoundingBox(new AABB(crystal.getX() - 0.4D, crystal.getY() + 1.15D, crystal.getZ() - 0.4D,
                crystal.getX() + 0.4D, crystal.getY() + 1.95D, crystal.getZ() + 0.4D));
        crystal.setCustomName(net.minecraft.network.chat.Component.literal("용암 결정체"));
        crystal.setCustomNameVisible(false);
        crystal.setGlowingTag(true);
        crystal.addTag(CRYSTAL_TAG);
        ItemStack crystalItem = new ItemStack(BuiltInRegistries.ITEM.get(
                new ResourceLocation("cataclysm", "lava_power_cell")));
        if (crystalItem.isEmpty()) crystalItem = new ItemStack(Blocks.REDSTONE_BLOCK.asItem());
        crystal.setItemSlot(EquipmentSlot.HEAD, crystalItem);
        CompoundTag data = crystal.getPersistentData();
        data.putFloat(CRYSTAL_HP, 200.0F);
        data.putUUID(BOSS_UUID, boss.getUUID());
        data.putUUID(BOMB_UUID, bomb.getUUID());
        data.putInt("LavaX", lavaPos.getX());
        data.putInt("LavaY", lavaPos.getY());
        data.putInt("LavaZ", lavaPos.getZ());
        level.addFreshEntity(crystal);
        return crystal;
    }

    @SubscribeEvent
    public static void onCrystalTick(LivingEvent.LivingTickEvent event) {
        if (!(event.getEntity() instanceof ArmorStand crystal)
                || !crystal.getTags().contains(CRYSTAL_TAG)
                || !(crystal.level() instanceof ServerLevel level)) return;

        crystal.setYRot(crystal.getYRot() + 2.0F);
        crystal.setYBodyRot(crystal.getYRot());
        double x = crystal.getX();
        double y = crystal.getY();
        double z = crystal.getZ();
        crystal.setBoundingBox(new AABB(x - 0.4D, y + 1.15D, z - 0.4D,
                x + 0.4D, y + 1.95D, z + 0.4D));
        if (crystal.tickCount % 5 == 0) {
            level.sendParticles(ParticleTypes.FLAME, x, y + 0.4D, z, 3, 0.16D, 0.18D, 0.16D, 0.002D);
        }
        BlockPos lava = new BlockPos(crystal.getPersistentData().getInt("LavaX"),
                crystal.getPersistentData().getInt("LavaY"),
                crystal.getPersistentData().getInt("LavaZ"));
        if (!level.getBlockState(lava).is(Blocks.LAVA)) crystal.discard();
    }

    @SubscribeEvent
    public static void onLivingHurt(LivingHurtEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim instanceof ArmorStand crystal && crystal.getTags().contains(CRYSTAL_TAG)) {
            event.setCanceled(true);
            CompoundTag data = crystal.getPersistentData();
            float health = data.getFloat(CRYSTAL_HP);
            health -= Math.max(0.0F, event.getAmount());
            data.putFloat(CRYSTAL_HP, health);
            if (crystal.level() instanceof ServerLevel level) {
                level.sendParticles(ParticleTypes.CRIT, crystal.getX(), crystal.getY() + 0.5D,
                        crystal.getZ(), 10, 0.25D, 0.25D, 0.25D, 0.12D);
                if (health <= 0.0F) destroyCrystal(level, crystal);
            }
            return;
        }

        Entity direct = event.getSource().getDirectEntity();
        if (victim instanceof net.minecraft.server.level.ServerPlayer
                && direct != null
                && FLARE_BOMB_ID.equals(BuiltInRegistries.ENTITY_TYPE.getKey(direct.getType()).toString())
                && direct instanceof Projectile projectile
                && isEnhancedBoss(projectile.getOwner())) {
            MobEffect brand = BuiltInRegistries.MOB_EFFECT.get(new ResourceLocation("cataclysm", "blazing_brand"));
            if (brand != null) victim.addEffect(new MobEffectInstance(brand, 60, 0));
        }
    }

    private static void destroyCrystal(ServerLevel level, ArmorStand crystal) {
        CompoundTag data = crystal.getPersistentData();
        UUID bombId = data.hasUUID(BOMB_UUID) ? data.getUUID(BOMB_UUID) : null;
        if (bombId != null) {
            Entity bomb = level.getEntity(bombId);
            if (bomb != null) bomb.discard();
        }
        BlockPos lava = new BlockPos(data.getInt("LavaX"), data.getInt("LavaY"), data.getInt("LavaZ"));
        if (level.getBlockState(lava).is(Blocks.LAVA)) level.setBlock(lava, Blocks.AIR.defaultBlockState(), 3);
        level.sendParticles(ParticleTypes.EXPLOSION, crystal.getX(), crystal.getY(), crystal.getZ(), 1, 0, 0, 0, 0);
        level.playSound(null, crystal.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.HOSTILE, 0.45F, 1.45F);
        crystal.discard();
    }

    @SubscribeEvent
    public static void onBossDeath(LivingDeathEvent event) {
        if (isEnhancedBoss(event.getEntity()) && event.getEntity().level() instanceof ServerLevel level) {
            cleanupBoss(level, event.getEntity());
        }
    }

    @SubscribeEvent
    public static void onBossLeave(EntityLeaveLevelEvent event) {
        if (isEnhancedBoss(event.getEntity()) && event.getEntity().level() instanceof ServerLevel level) {
            cleanupBoss(level, (LivingEntity) event.getEntity());
        }
    }

    private static void cleanupBoss(ServerLevel level, LivingEntity boss) {
        UUID id = boss.getUUID();
        SLAM_WAVES.remove(id);
        GROUND_PILLARS.remove(id);
        AABB area = boss.getBoundingBox().inflate(128.0D);
        for (ArmorStand crystal : level.getEntitiesOfClass(ArmorStand.class, area,
                e -> e.getTags().contains(CRYSTAL_TAG)
                        && e.getPersistentData().hasUUID(BOSS_UUID)
                        && id.equals(e.getPersistentData().getUUID(BOSS_UUID)))) {
            BlockPos lava = new BlockPos(crystal.getPersistentData().getInt("LavaX"),
                    crystal.getPersistentData().getInt("LavaY"),
                    crystal.getPersistentData().getInt("LavaZ"));
            if (level.getBlockState(lava).is(Blocks.LAVA)) level.setBlock(lava, Blocks.AIR.defaultBlockState(), 3);
            crystal.discard();
        }
        for (Entity entity : level.getEntities(boss, area,
                e -> LAVA_BOMB_ID.equals(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString()))) {
            if (entity instanceof Projectile projectile && projectile.getOwner() == boss) entity.discard();
        }
    }

    private static boolean isEnhancedBoss(Entity entity) {
        if (!(entity instanceof LivingEntity) || entity.getTags() == null) return false;
        return BOSS_ID.equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString())
                && entity.getTags().contains(BossEnhancementMod.ENHANCED_TAG);
    }

    private static int readAttackState(LivingEntity boss) {
        try {
            Method method = METHODS.computeIfAbsent(boss.getClass().getName(), key -> {
                try {
                    Method found = boss.getClass().getMethod("getAttackState");
                    found.setAccessible(true);
                    return found;
                } catch (ReflectiveOperationException error) {
                    throw new IllegalStateException(error);
                }
            });
            return ((Number) method.invoke(boss)).intValue();
        } catch (ReflectiveOperationException | IllegalStateException error) {
            return -1;
        }
    }

    private static int readAttackTick(LivingEntity boss) {
        try {
            Field field = attackTicksField;
            if (field == null) {
                Class<?> type = boss.getClass();
                while (type != null) {
                    try {
                        field = type.getDeclaredField("attackTicks");
                        field.setAccessible(true);
                        attackTicksField = field;
                        break;
                    } catch (NoSuchFieldException ignored) {
                        type = type.getSuperclass();
                    }
                }
            }
            return field == null ? -1 : field.getInt(boss);
        } catch (ReflectiveOperationException error) {
            return -1;
        }
    }

    private static boolean readBoolean(Entity entity, String methodName) {
        try {
            return Boolean.TRUE.equals(entity.getClass().getMethod(methodName).invoke(entity));
        } catch (ReflectiveOperationException error) {
            return false;
        }
    }

    private static BlockPos readBlockPos(Entity entity, String methodName) {
        try {
            Object value = entity.getClass().getMethod(methodName).invoke(entity);
            return value instanceof BlockPos pos ? pos : null;
        } catch (ReflectiveOperationException error) {
            return null;
        }
    }

    private static void invokeInt(Entity entity, String methodName, int value) {
        try {
            entity.getClass().getMethod(methodName, int.class).invoke(entity, value);
        } catch (ReflectiveOperationException ignored) {
        }
    }
}
