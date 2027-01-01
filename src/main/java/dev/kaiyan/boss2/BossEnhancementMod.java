package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;
import org.slf4j.Logger;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Mod(BossEnhancementMod.MOD_ID)
public final class BossEnhancementMod {
    public static final String MOD_ID = "boss2";
    public static final String ENHANCED_TAG = "CataclysmEnhanced";

    private static final String SCYLLA_ID = "cataclysm:scylla";
    private static final String MALEDICTUS_ID = "cataclysm:maledictus";
    private static final String NETHERITE_MONSTROSITY_ID = "cataclysm:netherite_monstrosity";
    private static final String IGNIS_ID = "cataclysm:ignis";

    private static final String SCYLLA_WATER_SPEAR =
            "com.github.L_Ender.cataclysm.entity.projectile.Water_Spear_Entity";
    private static final String SCYLLA_LIGHTNING_SPEAR =
            "com.github.L_Ender.cataclysm.entity.projectile.Lightning_Spear_Entity";
    private static final String SCYLLA_CUSTOM_SPEAR_TAG = "Boss2CustomScyllaSpear";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final DustParticleOptions RAGE_DUST =
            new DustParticleOptions(new Vector3f(0.98F, 0.055F, 0.025F), 1.85F);
    private static final DustParticleOptions MALEDICTUS_WING_MINT =
            new DustParticleOptions(new Vector3f(0.78F, 1.0F, 0.96F), 1.45F);
    private static final DustParticleOptions SCYLLA_WING_DUST =
            new DustParticleOptions(new Vector3f(0.23F, 0.83F, 0.91F), 1.35F);
    private static final ResourceLocation MALEDICTUS_ABYSSAL_CURSE_ID =
            new ResourceLocation("cataclysm", "abyssal_curse");

    private static final Map<String, Double> CONFIG_CACHE = new HashMap<>();
    private static final Set<String> REPORTED_REFLECTION_ERRORS = new HashSet<>();

    private static final Map<UUID, Deque<HalberdLine>> HALBERD_LINES = new HashMap<>();
    private static final Map<UUID, String> LAST_MELEE_TRIGGER = new HashMap<>();
    private static final Map<UUID, String> LAST_GRAB_VORTEX_TRIGGER = new HashMap<>();
    private static final Map<UUID, Boolean> MALEDICTUS_FULL_STACK_ULTIMATE = new HashMap<>();
    private static final Set<UUID> MALEDICTUS_ULTIMATE_HEALED = new HashSet<>();
    private static final Map<UUID, MaledictusUltimateWave> MALEDICTUS_ULTIMATE_WAVES = new HashMap<>();
    private static final Map<UUID, Long> MALEDICTUS_FIXED_DAMAGE_TICKS = new HashMap<>();
    private static final Map<UUID, Long> LAST_SCYLLA_FAN_TRIGGER = new HashMap<>();
    private static final Map<UUID, Deque<ScyllaLightningFan>> SCYLLA_FAN_QUEUES = new HashMap<>();
    private static final Map<UUID, GrabSequence> GRAB_SEQUENCES = new HashMap<>();
    private static final ResourceLocation SCYLLA_WETNESS_ID =
            new ResourceLocation("cataclysm", "wetness");
    private static final int SCYLLA_WETNESS_AMPLIFIER = 2; // Effect level III.
    private static final Map<UUID, Set<UUID>> SCYLLA_WET_PLAYERS = new HashMap<>();
    private static final Set<UUID> SCYLLA_WET_TRIGGERED = new HashSet<>();
    private static final Set<UUID> SCYLLA_THUNDERCLOUD_VOLLEY_TRIGGERED = new HashSet<>();
    private static final Set<UUID> PENDING_SCYLLA_WET_CLEANUP = new HashSet<>();
    private static final Map<UUID, GrabAxeSequence> GRAB_AXE_SEQUENCES = new HashMap<>();
    private static final Map<UUID, Long> GRAB_IMPACT_FIXED_DAMAGE_TICKS = new HashMap<>();

    public BossEnhancementMod() {
    }

    @Mod.EventBusSubscriber(modid = MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static final class Events {
        private Events() {
        }

        @SubscribeEvent
        public static void onLivingTick(LivingEvent.LivingTickEvent event) {
            LivingEntity entity = event.getEntity();
            if (!(entity.level() instanceof ServerLevel level) || !entity.isAlive()) {
                return;
            }

            if (isEnhanced(entity, MALEDICTUS_ID)) {
                runMaledictus(level, entity);
            } else if (isEnhanced(entity, SCYLLA_ID)) {
                runScylla(level, entity);
            } else if (isEnhanced(entity, NETHERITE_MONSTROSITY_ID)) {
                runNetheriteMonstrosity(level, entity);
            } else if (isEnhanced(entity, IGNIS_ID)) {
                IgnisEnhancement.tick(level, entity);
            }
        }

        @SubscribeEvent
        public static void onLivingDeath(LivingDeathEvent event) {
            Entity entity = event.getEntity();
            if (isEnhanced(entity, SCYLLA_ID)) {
                clearScyllaWetness(entity);
                SCYLLA_THUNDERCLOUD_VOLLEY_TRIGGERED.remove(entity.getUUID());
            }
            if (isEnhanced(entity, MALEDICTUS_ID)) {
                MALEDICTUS_ULTIMATE_WAVES.remove(entity.getUUID());
                MALEDICTUS_FULL_STACK_ULTIMATE.remove(entity.getUUID());
                MALEDICTUS_ULTIMATE_HEALED.remove(entity.getUUID());
            }
        }

        @SubscribeEvent
        public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
            Player player = event.getEntity();
            if (PENDING_SCYLLA_WET_CLEANUP.remove(player.getUUID())) {
                MobEffect wetness = BuiltInRegistries.MOB_EFFECT
                        .getOptional(SCYLLA_WETNESS_ID).orElse(null);
                if (wetness != null) {
                    player.removeEffect(wetness);
                }
            }
        }

        @SubscribeEvent
        public static void onLivingDamage(LivingDamageEvent event) {
            Entity attacker = event.getSource().getEntity();
            Entity direct = event.getSource().getDirectEntity();
            if (attacker instanceof Projectile projectile && projectile.getOwner() != null) {
                attacker = projectile.getOwner();
            }
            if (attacker == null && direct instanceof Projectile projectile) {
                attacker = projectile.getOwner();
            }
            if (attacker == null && direct != null) {
                Object caster = invoke(direct, "getCaster");
                if (caster instanceof Entity entity) {
                    attacker = entity;
                }
            }
            String directName = direct == null ? "" : direct.getClass().getSimpleName();

            Long fixedUltimateTick = MALEDICTUS_FIXED_DAMAGE_TICKS.get(event.getEntity().getUUID());
            if (fixedUltimateTick != null
                    && fixedUltimateTick.longValue() == event.getEntity().level().getGameTime()) {
                // Set the final post-mitigation amount so armor and resistance cannot
                // change the requested five-heart Mass Effect shockwave damage.
                event.setAmount(10.0F);
                MALEDICTUS_FIXED_DAMAGE_TICKS.remove(event.getEntity().getUUID());
            }

            // Ignis's native Flame_Strike_Entity already applies Blazing Brand
            // for 200 ticks and increments its amplifier on each successful hit.
            // Apply the same 10-second stacking behavior to every other Ignis attack.
            if (isEnhanced(attacker, IGNIS_ID)) {
                if (!directName.equals("Flame_Strike_Entity")) {
                    applyBlazingBrand(event.getEntity(), 200, 4);
                }
                return;
            }

            if (!isEnhanced(attacker, MALEDICTUS_ID)
                    || !(attacker instanceof LivingEntity boss)) {
                return;
            }
            if (isMaledictusPhantomArrow(direct)) {
                // Every phantom arrow hit deals exactly one heart.
                event.setAmount(2.0F);
            } else if (isMaledictusPhantomAxe(direct)) {
                // Every phantom axe/halberd hit deals exactly half a heart,
                // including ordinary attacks and the post-grab eight-way pattern.
                event.setAmount(1.0F);
            }

            if (getInt(invoke(boss, "getRageMeter"), 0) >= 5) {
                applyAbyssalCurse(event.getEntity());
            }
        }

        private static boolean isMaledictusPhantomArrow(Entity direct) {
            if (direct == null) {
                return false;
            }
            String name = direct.getClass().getSimpleName();
            if (name.equals("Phantom_Arrow_Entity")) {
                return true;
            }
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(direct.getType());
            return key != null && key.getNamespace().equals("cataclysm")
                    && key.getPath().equals("phantom_arrow");
        }

        private static boolean isMaledictusPhantomAxe(Entity direct) {
            if (direct == null) {
                return false;
            }

            // Cataclysm names the ground-rising phantom axe entity Phantom_Halberd_Entity.
            // Check the entity type as well as class names so every spawned instance is covered.
            String name = direct.getClass().getSimpleName();
            if (name.equals("Phantom_Halberd_Entity") || name.equals("Phantom_Axe_Entity")) {
                return true;
            }
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(direct.getType());
            return key != null && key.getNamespace().equals("cataclysm")
                    && (key.getPath().equals("phantom_halberd")
                    || key.getPath().equals("phantom_axe"));
        }

        private static void applyAbyssalCurse(LivingEntity target) {
            MobEffect effect = BuiltInRegistries.MOB_EFFECT
                    .getOptional(MALEDICTUS_ABYSSAL_CURSE_ID).orElse(null);
            if (effect == null) {
                if (REPORTED_REFLECTION_ERRORS.add("maledictus-abyssal-curse-missing")) {
                    LOGGER.error("[Cataclysm Boss Enhancement] Effect cataclysm:abyssal_curse was not registered.");
                }
                return;
            }

            MobEffectInstance current = target.getEffect(effect);
            // The requested first application is level 1; each later full-rage hit
            // increases the level by one, capped at level 5, and refreshes 5 seconds.
            int amplifier = current == null ? 1 : Math.min(5, current.getAmplifier() + 1);
            target.addEffect(new MobEffectInstance(effect, 5 * 20, amplifier, false, true, true));
        }

        private static void applyBlazingBrand(LivingEntity target) {
            applyBlazingBrand(target, 100, 255);
        }

        private static void applyBlazingBrand(LivingEntity target, int durationTicks, int maxAmplifier) {
            try {
                Class<?> modEffect = Class.forName("com.github.L_Ender.cataclysm.init.ModEffect");
                Field effectField = modEffect.getField("EFFECTBLAZING_BRAND");
                Object registryObject = effectField.get(null);
                Object effectValue = invoke(registryObject, "get");
                if (!(effectValue instanceof MobEffect effect)) {
                    return;
                }

                MobEffectInstance current = target.getEffect(effect);
                int amplifier = current == null ? 0
                        : Math.min(maxAmplifier, current.getAmplifier() + 1);
                target.addEffect(new MobEffectInstance(
                        effect, durationTicks, amplifier, false, true, true));
            } catch (Throwable throwable) {
                reportReflectionError("Apply Blazing Brand", throwable);
            }
        }

        @SubscribeEvent
        public static void onLivingHurt(LivingHurtEvent event) {
            if (isNativeThundercloudSpearDamage(event.getSource().getDirectEntity())) {
                event.setCanceled(true);
                return;
            }

            Entity attacker = event.getSource().getEntity();
            Entity direct = event.getSource().getDirectEntity();

            if (attacker instanceof Projectile projectile && projectile.getOwner() != null) {
                attacker = projectile.getOwner();
            }
            if (attacker == null && direct instanceof Projectile projectile) {
                attacker = projectile.getOwner();
            }
            if (isEnhanced(attacker, MALEDICTUS_ID) && attacker instanceof LivingEntity maledictus) {
                Long fixedDamageTick = GRAB_IMPACT_FIXED_DAMAGE_TICKS.get(event.getEntity().getUUID());
                if (fixedDamageTick != null
                        && fixedDamageTick == maledictus.level().getGameTime()
                        && getInt(invoke(maledictus, "getAttackState"), -1) == 33
                        && getInt(readField(maledictus, "attackTicks"), -1) == 2) {
                    // Suppress Cataclysm's smaller native finisher hit; the custom
                    // five-heart impact above is the only player hit for this slam.
                    event.setCanceled(true);
                    return;
                }
            }
            if (!isEnhanced(attacker, MALEDICTUS_ID) || !(attacker instanceof LivingEntity boss)) {
                return;
            }

            // During the grab sequence, only the currently selected player may be hit.
            if (getInt(invoke(boss, "getAttackState"), -1) == 29) {
                GrabSequence sequence = GRAB_SEQUENCES.get(boss.getUUID());
                if (sequence != null && sequence.currentTarget != null) {
                    if (!event.getEntity().getUUID().equals(sequence.currentTarget)) {
                        event.setCanceled(true);
                        return;
                    }
                }
            }

            int stacks = Math.max(0, Math.min(5, getInt(invoke(boss, "getRageMeter"), 0)));
            if (stacks <= 0) {
                return;
            }

            // Normalize Cataclysm's native rage scaling to the requested 30% per stack.
            String directName = direct == null ? "" : direct.getClass().getSimpleName();
            double existingPerStack = directName.equals("Phantom_Halberd_Entity") ? 0.10D
                    : directName.equals("Phantom_Arrow_Entity") ? 0.05D : 0.20D;

            double existingMultiplier = 1.0D + existingPerStack * stacks;
            double requestedMultiplier = 1.0D + 0.30D * stacks;
            event.setAmount((float) (event.getAmount() * requestedMultiplier / existingMultiplier));
        }

        private static void runMaledictus(ServerLevel level, LivingEntity boss) {
            int state = getInt(invoke(boss, "getAttackState"), 0);
            int attackTick = getInt(readField(boss, "attackTicks"), 0);
            long gameTime = level.getGameTime();
            UUID bossId = boss.getUUID();

            int rageStacks = Math.max(0, Math.min(5, getInt(invoke(boss, "getRageMeter"), 0)));
            if (boss.getHealth() <= boss.getMaxHealth() * 0.50F && boss.tickCount % 2 == 0) {
                drawMaledictusSideSparks(level, boss);
            }
            if (rageStacks >= 5 && boss.tickCount % 2 == 0) {
                drawRageAura(level, boss);
            }

            // State 7 is Cataclysm's existing Mass Effect ultimate. Latch the
            // full-stack condition when it begins because the native attack resets rage at tick 34.
            if (state == 7) {
                MALEDICTUS_FULL_STACK_ULTIMATE.putIfAbsent(bossId, rageStacks >= 5);
                if (attackTick == 34 && MALEDICTUS_FULL_STACK_ULTIMATE.getOrDefault(bossId, false)
                        && MALEDICTUS_ULTIMATE_HEALED.add(bossId)) {
                    // Full-stack Mass Effect restores 5% of maximum health.
                    boss.heal(boss.getMaxHealth() * 0.05F);
                }
                if (attackTick == 34 && !MALEDICTUS_ULTIMATE_WAVES.containsKey(bossId)) {
                    // Start the 30-block expanding ring at Mass Effect's native impact frame.
                    MALEDICTUS_ULTIMATE_WAVES.put(bossId,
                            new MaledictusUltimateWave(boss.getX(), boss.getY() + 0.12D,
                                    boss.getZ(), gameTime));
                }
            } else {
                // Cataclysm's native Mass Effect chance is 7% per rage stack (35% at 5).
                // Clear its 150-tick cooldown while idle at full rage so the native
                // probability is rolled repeatedly instead of only once per cooldown.
                if (rageStacks >= 5) {
                    setIntField(boss, "masseffect_cooldown", 0);
                }
                MALEDICTUS_FULL_STACK_ULTIMATE.remove(bossId);
                MALEDICTUS_ULTIMATE_HEALED.remove(bossId);
            }

            String meleeKey = (boss.tickCount - attackTick) + ":" + state + ":" + attackTick;
            if (isMaledictusMeleeFrame(state, attackTick)
                    && !meleeKey.equals(LAST_MELEE_TRIGGER.get(boss.getUUID()))) {
                LAST_MELEE_TRIGGER.put(boss.getUUID(), meleeKey);
                enqueueHalberdLine(boss, gameTime);
            }
            processHalberdLines(boss, gameTime);

            // The finisher burst and radial phantom axes only occur after a successful grab.
            if (state == 33 && attackTick == 2) {
                String impactKey = (boss.tickCount - attackTick) + ":grab-impact";
                GrabSequence activeGrab = GRAB_SEQUENCES.get(bossId);
                if (activeGrab != null && activeGrab.succeeded
                        && !impactKey.equals(LAST_GRAB_VORTEX_TRIGGER.get(bossId))) {
                    LAST_GRAB_VORTEX_TRIGGER.put(bossId, impactKey);
                    spawnGrabFinisherImpact(level, boss, gameTime);
                }
            }
            processGrabAxeSequence(boss, gameTime);
            handleGrabSequence(level, boss, state, attackTick);
            processMaledictusUltimateWave(level, boss, gameTime);
        }

        private static void processMaledictusUltimateWave(ServerLevel level, LivingEntity boss, long gameTime) {
            MaledictusUltimateWave wave = MALEDICTUS_ULTIMATE_WAVES.get(boss.getUUID());
            if (wave == null) {
                return;
            }

            double radius = Math.min(30.0D, gameTime - wave.startedAt + 1.0D);
            int particleCount = Math.max(24, (int) Math.ceil(radius * 6.0D));
            for (int i = 0; i < particleCount; i++) {
                double angle = Math.PI * 2.0D * i / particleCount;
                double x = wave.x + Math.cos(angle) * radius;
                double z = wave.z + Math.sin(angle) * radius;
                level.sendParticles(MALEDICTUS_WING_MINT,
                        x, wave.y, z, 1, 0.025D, 0.035D, 0.025D, 0.0D);
            }

            for (Player player : level.players()) {
                if (!player.isAlive() || player.isSpectator()
                        || wave.hitTargets.contains(player.getUUID())) {
                    continue;
                }
                double horizontalX = player.getX() - wave.x;
                double horizontalZ = player.getZ() - wave.z;
                double horizontalDistance = Math.sqrt(horizontalX * horizontalX + horizontalZ * horizontalZ);
                if (horizontalDistance > radius + 0.75D
                        || player.distanceToSqr(wave.x, wave.y, wave.z) > 30.0D * 30.0D) {
                    continue;
                }

                wave.hitTargets.add(player.getUUID());
                setIntField(player, "invulnerableTime", 0);
                MALEDICTUS_FIXED_DAMAGE_TICKS.put(player.getUUID(), gameTime);
                if (!player.hurt(boss.damageSources().magic(), 10.0F)) {
                    MALEDICTUS_FIXED_DAMAGE_TICKS.remove(player.getUUID());
                }
            }

            if (radius >= 30.0D) {
                MALEDICTUS_ULTIMATE_WAVES.remove(boss.getUUID());
            }
        }

        private static void spawnGrabFinisherImpact(ServerLevel level, LivingEntity boss, long gameTime) {
            // Sharp mint-colored burst at the exact moment the successful grab finisher lands.
            double centerX = boss.getX();
            double centerY = boss.getY() + Math.max(0.9D, boss.getBbHeight() * 0.45D);
            double centerZ = boss.getZ();

            for (int i = 0; i < 96; i++) {
                double angle = (Math.PI * 2.0D * i) / 96.0D;
                double vertical = Math.sin(i * 2.399963229728653D) * 0.42D;
                double horizontal = Math.sqrt(Math.max(0.0D, 1.0D - vertical * vertical));
                double dirX = Math.cos(angle) * horizontal;
                double dirZ = Math.sin(angle) * horizontal;
                double px = centerX + dirX * 0.45D;
                double py = centerY + vertical * 0.45D;
                double pz = centerZ + dirZ * 0.45D;

                level.sendParticles(MALEDICTUS_WING_MINT, px, py, pz,
                        0, dirX * 0.48D, vertical * 0.42D + 0.08D,
                        dirZ * 0.48D, 1.0D);
            }
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.CLOUD,
                    centerX, centerY, centerZ, 28,
                    0.55D, 0.35D, 0.55D, 0.10D);

            // Fixed five-heart damage to every non-spectator player within 30 blocks.
            // The grabbed player is included in this "all players" impact.
            double radiusSqr = 30.0D * 30.0D;
            for (Player player : level.players()) {
                if (!player.isAlive() || player.isSpectator()
                        || player.distanceToSqr(centerX, centerY, centerZ) > radiusSqr) {
                    continue;
                }
                GRAB_IMPACT_FIXED_DAMAGE_TICKS.put(player.getUUID(), gameTime);
                player.hurt(boss.damageSources().magic(), 10.0F);
            }

            // Replace the old spiral with eight straight lines of ground-rising phantom axes.
            GRAB_AXE_SEQUENCES.put(boss.getUUID(),
                    new GrabAxeSequence(boss.getX(), boss.getZ(), boss.getY(), gameTime));
        }

        private static void processGrabAxeSequence(LivingEntity boss, long gameTime) {
            GrabAxeSequence sequence = GRAB_AXE_SEQUENCES.get(boss.getUUID());
            if (sequence == null || gameTime < sequence.nextSpawnAt) {
                return;
            }

            for (int direction = 0; direction < 8; direction++) {
                double angle = direction * (Math.PI / 4.0D);
                double x = sequence.originX + Math.cos(angle) * sequence.nextDistance;
                double z = sequence.originZ + Math.sin(angle) * sequence.nextDistance;

                // Call Cataclysm's own terrain-aware Phantom_Halberd spawner.
                invoke(boss, "spawnHalberd", x, z,
                        sequence.originY - 5.0D, sequence.originY + 3.0D,
                        (float) angle, 0);
            }

            sequence.nextDistance++;
            sequence.nextSpawnAt = gameTime + 4L; // 0.2 seconds, inside to outside.
            if (sequence.nextDistance > 15) {
                GRAB_AXE_SEQUENCES.remove(boss.getUUID());
            }
        }

        private static boolean isMaledictusMeleeFrame(int state, int tick) {
            return switch (state) {
                case 1 -> tick == 25;                         // ordinary swing
                case 9 -> tick == 4;                          // landing slam
                case 11, 12, 13, 14 -> tick == 24;           // continuous charge begins
                case 15, 16, 17 -> tick == 16;               // dash attacks
                case 18 -> tick == 20 || tick == 34;         // spinning swings
                case 19, 21 -> tick == 12 || tick == 24;     // combo swings
                case 22, 23 -> tick == 23 || tick == 33;     // uppercuts
                case 25 -> tick == 4 || tick == 37;          // aerial slam impacts
                case 26 -> tick == 15;                       // opening melee strike
                case 27 -> tick == 20;                       // halberd swing
                case 33 -> tick == 2;                        // grab finisher slam
                default -> false;
            };
        }

        private static void enqueueHalberdLine(LivingEntity boss, long gameTime) {
            double yaw = Math.toRadians(getFloat(readField(boss, "yBodyRot"), boss.getYRot())) + Math.PI / 2.0D;
            HALBERD_LINES.computeIfAbsent(boss.getUUID(), ignored -> new ArrayDeque<>())
                    .addLast(new HalberdLine(boss.getX(), boss.getZ(), yaw, gameTime));
        }

        private static void processHalberdLines(LivingEntity boss, long gameTime) {
            Deque<HalberdLine> lines = HALBERD_LINES.get(boss.getUUID());
            if (lines == null || lines.isEmpty()) {
                return;
            }

            Iterator<HalberdLine> iterator = lines.iterator();
            while (iterator.hasNext()) {
                HalberdLine line = iterator.next();
                if (gameTime < line.nextSpawnAt) {
                    continue;
                }

                double distance = line.nextDistance;
                double x = line.originX + Math.cos(line.yaw) * distance;
                double z = line.originZ + Math.sin(line.yaw) * distance;

                // Reuse Cataclysm's own ground placement and phantom-halberd entity.
                invoke(boss, "spawnHalberd",
                        x, z, boss.getY() - 5.0D, boss.getY() + 3.0D,
                        (float) line.yaw, 0);

                line.nextDistance++;
                line.nextSpawnAt = gameTime + 6L; // 0.3 seconds at 20 TPS
                if (line.nextDistance > 10) {
                    iterator.remove();
                }
            }

            if (lines.isEmpty()) {
                HALBERD_LINES.remove(boss.getUUID());
            }
        }

        private static void handleGrabSequence(ServerLevel level, LivingEntity entity, int state, int attackTick) {
            if (!(entity instanceof Mob boss)) {
                return;
            }

            UUID id = boss.getUUID();
            GrabSequence sequence = GRAB_SEQUENCES.get(id);

            if ((state == 28 || state == 29) && sequence == null) {
                sequence = createGrabSequence(level, boss);
                if (sequence != null) {
                    GRAB_SEQUENCES.put(id, sequence);
                    setTarget(boss, playerById(level, sequence.currentTarget));
                }
            }

            if (sequence == null) {
                return;
            }

            if (state == 28) {
                Player current = playerById(level, sequence.currentTarget);
                if (current == null) {
                    GRAB_SEQUENCES.remove(id);
                    return;
                }
                setTarget(boss, current);
                invoke(boss, "setWeapon", 3);
                if (attackTick >= 26) {
                    invoke(boss, "setAttackState", 29);
                }
                return;
            }

            if (state == 29) {
                Player current = playerById(level, sequence.currentTarget);
                if (current == null) {
                    sequence.failed = true;
                    return;
                }
                setTarget(boss, current);
                UUID activeTarget = sequence.currentTarget;
                if (boss.getPassengers().stream().anyMatch(passenger ->
                        passenger.getUUID().equals(activeTarget))) {
                    sequence.succeeded = true;
                }
                return;
            }

            if (state == 31 || state == 32 || state == 33) {
                UUID activeTarget = sequence.currentTarget;
                if (boss.getPassengers().stream().anyMatch(passenger ->
                        passenger.getUUID().equals(activeTarget))) {
                    sequence.succeeded = true;
                }
                return;
            }

            if (state == 30) {
                sequence.failed = true;
                return;
            }

            if (state == 0) {
                if (!sequence.succeeded || sequence.failed) {
                    GRAB_SEQUENCES.remove(id);
                    return;
                }

                Player next = findNextGrabTarget(level, boss, sequence);
                if (next == null) {
                    GRAB_SEQUENCES.remove(id);
                    return;
                }

                sequence.currentTarget = next.getUUID();
                sequence.succeeded = false;
                sequence.failed = false;
                setTarget(boss, next);
                invoke(boss, "setWeapon", 3);
                setIntField(boss, "grab_cooldown", 0);
                invoke(boss, "setAttackState", 28);
                return;
            }

            if (state != 28 && state != 29 && state != 30 && state != 31 && state != 32 && state != 33) {
                GRAB_SEQUENCES.remove(id);
            }
        }

        private static GrabSequence createGrabSequence(ServerLevel level, Mob boss) {
            List<Player> candidates = nearbyPlayers(level, boss, 9.0D);
            if (candidates.isEmpty()) {
                return null;
            }

            LivingEntity current = getTarget(boss);
            Player first = current instanceof Player player && candidates.contains(player)
                    ? player : candidates.get(0);

            GrabSequence sequence = new GrabSequence();
            sequence.currentTarget = first.getUUID();
            sequence.visited.add(first.getUUID());
            return sequence;
        }

        private static Player findNextGrabTarget(ServerLevel level, Mob boss, GrabSequence sequence) {
            for (Player candidate : nearbyPlayers(level, boss, 9.0D)) {
                if (!sequence.visited.contains(candidate.getUUID())) {
                    sequence.visited.add(candidate.getUUID());
                    return candidate;
                }
            }
            return null;
        }

        private static List<Player> nearbyPlayers(ServerLevel level, Mob boss, double radius) {
            double maxDistance = radius * radius;
            List<Player> players = new ArrayList<>();
            for (Player player : level.players()) {
                if (player.isAlive() && !player.isSpectator()
                        && !player.isCreative() && player.distanceToSqr(boss) <= maxDistance) {
                    players.add(player);
                }
            }
            players.sort(Comparator.comparingDouble(player -> player.distanceToSqr(boss)));
            return players;
        }

        private static Player playerById(ServerLevel level, UUID id) {
            if (id == null) {
                return null;
            }
            Entity entity = level.getEntity(id);
            return entity instanceof Player player && player.isAlive() ? player : null;
        }

        private static void drawMaledictusSideSparks(ServerLevel level, LivingEntity boss) {
            // Do not trace or fill the wings. Show only a few isolated mint glints
            // just outside the left and right sides of the boss.
            double yaw = Math.toRadians(getFloat(readField(boss, "yBodyRot"), boss.getYRot()));
            double sideX = Math.cos(yaw);
            double sideZ = Math.sin(yaw);
            double backX = Math.sin(yaw);
            double backZ = -Math.cos(yaw);
            double baseY = boss.getY() + boss.getBbHeight() * 0.48D;
            double drift = Math.sin(boss.tickCount * 0.16D) * 0.12D;

            for (int wingSide : new int[]{-1, 1}) {
                for (int i = 0; i < 4; i++) {
                    double outward = boss.getBbWidth() * 0.5D + 0.30D + i * 0.32D;
                    double rear = (i % 2 == 0 ? -0.32D : 0.28D) + drift;
                    double x = boss.getX() + sideX * wingSide * outward + backX * rear;
                    double z = boss.getZ() + sideZ * wingSide * outward + backZ * rear;
                    double y = baseY + (i % 3) * 0.32D + Math.sin(boss.tickCount * 0.11D + i) * 0.08D;

                    level.sendParticles(MALEDICTUS_WING_MINT, x, y, z,
                            1, 0.006D, 0.012D, 0.006D, 0.0D);
                }
            }
        }

        private static void drawRageAura(ServerLevel level, LivingEntity boss) {
            // A restrained red flame flicker hugs the body instead of a large external aura.
            double baseY = boss.getY() + 0.15D;
            double height = Math.max(1.0D, boss.getBbHeight() * 0.9D);
            for (int i = 0; i < 8; i++) {
                double angle = (i / 8.0D) * Math.PI * 2.0D + boss.tickCount * 0.035D;
                double radius = Math.max(0.45D, boss.getBbWidth() * 0.38D);
                double x = boss.getX() + Math.cos(angle) * radius;
                double z = boss.getZ() + Math.sin(angle) * radius;
                double y = baseY + ((i * 3 + boss.tickCount) % 10) / 10.0D * height;
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.FLAME,
                        x, y, z, 1, 0.025D, 0.045D, 0.025D, 0.003D);
                if (i % 2 == 0) {
                    level.sendParticles(RAGE_DUST, x, y, z, 1,
                            0.015D, 0.025D, 0.015D, 0.0D);
                }
            }
        }

        private static void runNetheriteMonstrosity(ServerLevel level, LivingEntity boss) {
            NetheriteMonstrosityEnhancement.tick(level, boss);
        }

        private static void runScylla(ServerLevel level, LivingEntity boss) {
            updateScyllaWetness(level, boss);
            int state = getInt(invoke(boss, "getAttackState"), 0);
            int attackTick = getInt(readField(boss, "attackTicks"), 0);
            long gameTime = level.getGameTime();

            if (state != 9 || attackTick < 110) {
                SCYLLA_THUNDERCLOUD_VOLLEY_TRIGGERED.remove(boss.getUUID());
            }
            if (state == 9 && attackTick == 115
                    && SCYLLA_THUNDERCLOUD_VOLLEY_TRIGGERED.add(boss.getUUID())) {
                spawnThundercloudLightningVolley(level, boss);
            }
            if (state == 9 && attackTick >= 115 && attackTick <= 160) {
                discardNativeThundercloudSpears(level, boss);
            }

            // The custom three-leap replay has been removed. Scylla keeps only
            // Cataclysm's original single anchor jump cycle.
            // Disable Scylla's wave attack entirely. Its native AI goal checks this
            // cooldown before starting state 8; force it to stay disabled.
            setIntField(boss, "wave_cooldown", 1_000_000);

            // Continue any queued fan-lightning sequence, one distance ring at a time.
            processScyllaFanLightning(boss, gameTime);

            // Clear any waves left by an earlier attack and cancel state 8 before
            // Scylla processes its native wave attack frames.
            discardScyllaWaves(level, boss);
            if (state == 8) {
                invoke(boss, "setEye", false);
                invoke(boss, "setAttackState", 0);
                return;
            }

            int scyllaPhase = getInt(invoke(boss, "isPhase"), 0);
            if (scyllaPhase >= 1 && boss.tickCount % 3 == 0) {
                drawScyllaWings(level, boss);
            }

            // Keep native spear and non-repeating anchor behavior; only the custom
            // three-consecutive-leap sequence has been removed.
            if (state == 11 && attackTick == 27) {
                spawnRandomScyllaSpears(level, boss, false, 20);
            }
            if (state == 10 && attackTick == 27) {
                spawnRandomScyllaSpears(level, boss, true, 20);
            }
            if (state == 10 && attackTick == 32 && getInt(invoke(boss, "isPhase"), 0) >= 2) {
                // The native phase-2 volley adds two more aimed spears. Add twenty
                // non-homing companions for each of those two native shots.
                spawnRandomScyllaSpears(level, boss, true, 40);
            }
            if (state == 9 && attackTick == 115) {
                strikeNearbyPlayers(level, boss, 20.0D);
            }
            if (state == 18 && attackTick == 39) {
                // State 18 performs its first lightning slam at tick 25 and second at tick 53.
                spawnRadialWaterSpears(level, boss, 20);
            }

            if (boss.getHealth() <= boss.getMaxHealth() * 0.50F
                    && isScyllaBasicAttackFrame(state, attackTick)
                    && LAST_SCYLLA_FAN_TRIGGER.getOrDefault(boss.getUUID(), Long.MIN_VALUE) != gameTime) {
                LAST_SCYLLA_FAN_TRIGGER.put(boss.getUUID(), gameTime);
                enqueueScyllaFanLightning(boss, gameTime);
                processScyllaFanLightning(boss, gameTime);
            }

        }

        private static void drawScyllaWings(ServerLevel level, LivingEntity boss) {
            double yaw = Math.toRadians(getFloat(readField(boss, "yBodyRot"), boss.getYRot()));
            double sideX = Math.cos(yaw);
            double sideZ = Math.sin(yaw);
            double backX = Math.sin(yaw);
            double backZ = -Math.cos(yaw);
            double baseY = boss.getY() + boss.getBbHeight() * 0.76D;
            double flap = Math.sin(boss.tickCount * 0.16D) * 0.08D;

            for (int wingSide : new int[]{-1, 1}) {
                double rootX = boss.getX() + sideX * wingSide * 0.46D + backX * 0.35D;
                double rootZ = boss.getZ() + sideZ * wingSide * 0.46D + backZ * 0.35D;

                // A slim outer contour rises near the shoulder and bends downward at the tip.
                for (int step = 0; step <= 8; step++) {
                    double progress = step / 8.0D;
                    double span = 0.35D + progress * 3.65D;
                    double sweep = 0.10D + progress * 0.62D;
                    double x = rootX + sideX * wingSide * span + backX * sweep;
                    double z = rootZ + sideZ * wingSide * span + backZ * sweep;
                    double centerY = baseY + 0.35D * Math.sin(progress * Math.PI * 0.9D)
                            - 1.35D * progress * progress + flap * progress;
                    double width = 0.18D + 0.82D * Math.sin(progress * Math.PI * 0.82D);
                    double upperY = centerY + width * 0.42D;
                    double lowerY = centerY - width * 0.48D;

                    level.sendParticles(SCYLLA_WING_DUST, x, upperY, z,
                            1, 0.006D, 0.008D, 0.006D, 0.0D);
                    level.sendParticles(SCYLLA_WING_DUST, x + backX * width * 0.24D,
                            lowerY, z + backZ * width * 0.24D,
                            1, 0.006D, 0.008D, 0.006D, 0.0D);

                    // Add the center branch while keeping the existing wing edges in place.
                    double branchY = baseY - 1.35D * progress + flap * progress;
                    level.sendParticles(SCYLLA_WING_DUST, x, branchY, z,
                            1, 0.006D, 0.008D, 0.006D, 0.0D);
                }

                // A few short feather ribs add shape without filling the whole wing with particles.
                for (int feather = 0; feather < 3; feather++) {
                    double progress = 0.25D + feather * 0.22D;
                    double span = 0.35D + progress * 3.65D;
                    double sweep = 0.10D + progress * 0.62D;
                    double x = rootX + sideX * wingSide * span + backX * sweep;
                    double z = rootZ + sideZ * wingSide * span + backZ * sweep;
                    double centerY = baseY + 0.35D * Math.sin(progress * Math.PI * 0.9D)
                            - 1.35D * progress * progress + flap * progress;
                    double featherX = x + backX * 0.48D - sideX * wingSide * 0.24D;
                    double featherZ = z + backZ * 0.48D - sideZ * wingSide * 0.24D;
                    level.sendParticles(SCYLLA_WING_DUST, featherX, centerY - 0.12D,
                            featherZ, 1, 0.006D, 0.008D, 0.006D, 0.0D);
                }
            }
        }

        private static void updateScyllaWetness(ServerLevel level, LivingEntity boss) {
            UUID bossId = boss.getUUID();
            if (!SCYLLA_WET_TRIGGERED.contains(bossId)
                    && boss.getHealth() <= boss.getMaxHealth() * 0.50F) {
                SCYLLA_WET_TRIGGERED.add(bossId);
            }
            if (!SCYLLA_WET_TRIGGERED.contains(bossId)) {
                return;
            }

            MobEffect wetness = BuiltInRegistries.MOB_EFFECT
                    .getOptional(SCYLLA_WETNESS_ID).orElse(null);
            if (wetness == null) {
                if (REPORTED_REFLECTION_ERRORS.add("scylla-wetness-effect-missing")) {
                    LOGGER.error("[Cataclysm Boss Enhancement] Effect cataclysm:wetness was not registered.");
                }
                return;
            }

            Set<UUID> affectedPlayers = SCYLLA_WET_PLAYERS.computeIfAbsent(
                    bossId, ignored -> new HashSet<>());
            double rangeSqr = 40.0D * 40.0D;

            // Reapply a short duration every tick while the player remains in range.
            // This behaves as an effectively infinite effect without an unbounded duration value.
            for (Player player : level.players()) {
                if (!player.isAlive() || player.isSpectator()
                        || player.distanceToSqr(boss) > rangeSqr) {
                    continue;
                }
                affectedPlayers.add(player.getUUID());
                player.addEffect(new MobEffectInstance(
                        wetness, 40, SCYLLA_WETNESS_AMPLIFIER, false, true, true));
            }

            // The effect is removed immediately when a tracked player leaves the 40-block
            // radius or changes dimension. Players who enter later receive it as well.
            Iterator<UUID> iterator = affectedPlayers.iterator();
            while (iterator.hasNext()) {
                UUID playerId = iterator.next();
                ServerPlayer player = level.getServer().getPlayerList().getPlayer(playerId);
                if (player == null) {
                    continue;
                }
                if (player.level() != level || player.distanceToSqr(boss) > rangeSqr) {
                    player.removeEffect(wetness);
                    iterator.remove();
                }
            }
        }

        private static void clearScyllaWetness(Entity bossEntity) {
            UUID bossId = bossEntity.getUUID();
            Set<UUID> affectedPlayers = SCYLLA_WET_PLAYERS.remove(bossId);
            SCYLLA_WET_TRIGGERED.remove(bossId);
            if (affectedPlayers == null || affectedPlayers.isEmpty()) {
                return;
            }

            var server = bossEntity.getServer();
            MobEffect wetness = BuiltInRegistries.MOB_EFFECT
                    .getOptional(SCYLLA_WETNESS_ID).orElse(null);
            for (UUID playerId : affectedPlayers) {
                ServerPlayer player = server == null ? null : server.getPlayerList().getPlayer(playerId);
                if (player != null) {
                    if (wetness != null) {
                        player.removeEffect(wetness);
                    }
                } else {
                    PENDING_SCYLLA_WET_CLEANUP.add(playerId);
                }
            }
        }

        private static boolean isScyllaBasicAttackFrame(int state, int tick) {
            return switch (state) {
                case 1, 2 -> tick == 15;
                case 3 -> tick == 16 || tick == 30;
                case 4 -> tick == 16 || tick == 28;
                case 5 -> tick == 17;
                case 7 -> tick == 29 || tick == 40 || tick == 51;
                case 27 -> tick == 11;
                default -> false;
            };
        }

        private static void enqueueScyllaFanLightning(LivingEntity boss, long gameTime) {
            double forwardAngle = Math.toRadians(getFloat(readField(boss, "yBodyRot"), boss.getYRot()))
                    + Math.PI / 2.0D;
            double minY = boss.getY() - 2.0D;
            double maxY = boss.getY() + 5.0D;

            SCYLLA_FAN_QUEUES.computeIfAbsent(boss.getUUID(), ignored -> new ArrayDeque<>())
                    .addLast(new ScyllaLightningFan(
                            boss.getX(), boss.getZ(), minY, maxY, forwardAngle, gameTime));
        }

        private static void processScyllaFanLightning(LivingEntity boss, long gameTime) {
            Deque<ScyllaLightningFan> queue = SCYLLA_FAN_QUEUES.get(boss.getUUID());
            if (queue == null || queue.isEmpty()) {
                return;
            }

            ScyllaLightningFan fan = queue.peekFirst();
            if (gameTime < fan.nextSpawnAt) {
                return;
            }

            double spread = Math.toRadians(70.0D);
            double d = fan.nextDistance;

            // Spawn the three directions at the same radius, starting at one block
            // and moving outward by one block every four ticks (0.2 seconds).
            for (int branch = -1; branch <= 1; branch++) {
                double angle = fan.forwardAngle + branch * spread;
                double dirX = Math.cos(angle);
                double dirZ = Math.sin(angle);
                invoke(boss, "spawnLightning",
                        fan.originX + dirX * d,
                        fan.originZ + dirZ * d,
                        fan.minY, fan.maxY, (float) angle, 0, 2.0F);
            }

            fan.nextDistance++;
            if (fan.nextDistance > 6) {
                queue.removeFirst();
            } else {
                fan.nextSpawnAt = gameTime + 4L;
            }

            if (queue.isEmpty()) {
                SCYLLA_FAN_QUEUES.remove(boss.getUUID());
            }
        }

        private static void discardScyllaWaves(ServerLevel level, LivingEntity boss) {
            List<Entity> waves = level.getEntitiesOfClass(Entity.class,
                    boss.getBoundingBox().inflate(48.0D),
                    entity -> entity.getClass().getName().equals(
                            "com.github.L_Ender.cataclysm.entity.effect.Wave_Entity")
                            && boss.getUUID().equals(invoke(entity, "getOwner") instanceof Entity owner
                            ? owner.getUUID() : null));
            for (Entity wave : waves) {
                wave.discard();
            }
        }

        private static void spawnRandomScyllaSpears(ServerLevel level, LivingEntity boss,
                                                     boolean lightning, int count) {
            // Spawn each spear outside Scylla's hitbox, on the same side as its travel
            // direction. This prevents the extra volley from starting inside the boss.
            double spawnRadius = boss.getBbWidth() * 0.5D + 0.65D;
            double spawnY = boss.getY() + Math.max(boss.getBbHeight() * 0.80D, 1.25D);

            for (int i = 0; i < count; i++) {
                double yaw = ThreadLocalRandom.current().nextDouble(0.0D, Math.PI * 2.0D);
                double pitch = ThreadLocalRandom.current().nextDouble(-0.36D, -0.20D);
                double horizontal = Math.cos(pitch);
                Vec3 direction = new Vec3(Math.cos(yaw) * horizontal,
                        Math.sin(pitch), Math.sin(yaw) * horizontal).normalize();
                double spawnX = boss.getX() + direction.x * spawnRadius;
                double spawnZ = boss.getZ() + direction.z * spawnRadius;
                spawnScyllaSpear(level, boss, lightning, direction, spawnX, spawnY, spawnZ);
            }
        }

        private static void spawnThundercloudLightningVolley(ServerLevel level, LivingEntity boss) {
            // One 64-spear burst: eight compass directions, eight close-spread spears per direction.
            double spawnRadius = boss.getBbWidth() * 0.5D + 0.65D;
            double spawnY = boss.getY() + Math.max(boss.getBbHeight() * 0.80D, 1.25D);
            double pitch = Math.toRadians(-12.0D);

            for (int directionIndex = 0; directionIndex < 8; directionIndex++) {
                double baseYaw = directionIndex * (Math.PI / 4.0D);
                for (int spearIndex = 0; spearIndex < 8; spearIndex++) {
                    double spread = Math.toRadians(-4.5D
                            + (9.0D * spearIndex / 7.0D));
                    double yaw = baseYaw + spread;
                    double horizontal = Math.cos(pitch);
                    Vec3 direction = new Vec3(
                            Math.cos(yaw) * horizontal,
                            Math.sin(pitch),
                            Math.sin(yaw) * horizontal
                    ).normalize();
                    double x = boss.getX() + direction.x * spawnRadius;
                    double z = boss.getZ() + direction.z * spawnRadius;
                    spawnScyllaSpear(level, boss, true, direction, x, spawnY, z);
                }
            }
        }

        private static void discardNativeThundercloudSpears(ServerLevel level, LivingEntity boss) {
            AABB area = boss.getBoundingBox().inflate(80.0D, 40.0D, 80.0D);
            List<Entity> nativeSpears = level.getEntitiesOfClass(Entity.class, area, entity ->
                    (entity.getClass().getName().equals(SCYLLA_WATER_SPEAR)
                            || entity.getClass().getName().equals(SCYLLA_LIGHTNING_SPEAR))
                            && !entity.getPersistentData().getBoolean(SCYLLA_CUSTOM_SPEAR_TAG)
                            && invoke(entity, "getOwner") == boss
            );
            for (Entity spear : nativeSpears) {
                spear.discard();
            }
        }

        private static boolean isNativeThundercloudSpearDamage(Entity direct) {
            if (direct == null
                    || (!direct.getClass().getName().equals(SCYLLA_WATER_SPEAR)
                    && !direct.getClass().getName().equals(SCYLLA_LIGHTNING_SPEAR))
                    || direct.getPersistentData().getBoolean(SCYLLA_CUSTOM_SPEAR_TAG)) {
                return false;
            }

            Object owner = invoke(direct, "getOwner");
            if (!(owner instanceof LivingEntity boss) || !isEnhanced(boss, SCYLLA_ID)) {
                return false;
            }
            int state = getInt(invoke(boss, "getAttackState"), 0);
            int attackTick = getInt(readField(boss, "attackTicks"), 0);
            return state == 9 && attackTick >= 115 && attackTick <= 160;
        }

        private static void spawnRadialWaterSpears(ServerLevel level, LivingEntity boss, int count) {
            // Keep the circular volley above the ground and outside Scylla's hitbox.
            double spawnRadius = boss.getBbWidth() * 0.5D + 0.65D;
            double spawnY = boss.getY() + Math.max(boss.getBbHeight() * 0.80D, 1.25D);
            for (int i = 0; i < count; i++) {
                double angle = Math.PI * 2.0D * i / count;
                Vec3 direction = new Vec3(Math.cos(angle), -0.25D, Math.sin(angle)).normalize();
                double spawnX = boss.getX() + direction.x * spawnRadius;
                double spawnZ = boss.getZ() + direction.z * spawnRadius;
                spawnScyllaSpear(level, boss, false, direction, spawnX, spawnY, spawnZ);
            }
        }

        private static void spawnScyllaSpear(ServerLevel level, LivingEntity boss, boolean lightning,
                                              Vec3 direction, double x, double y, double z) {
            String className = lightning ? SCYLLA_LIGHTNING_SPEAR : SCYLLA_WATER_SPEAR;
            try {
                Class<?> spearClass = Class.forName(className);
                Constructor<?> constructor = spearClass.getConstructor(
                        LivingEntity.class, Vec3.class, Level.class, float.class, double.class);

                float damage = (float) configNumber("Scylla", "SpearDamage",
                        boss.getAttributeValue(Attributes.ATTACK_DAMAGE));
                Entity spear = (Entity) constructor.newInstance(boss, direction, level, damage, 2.0D);
                float yaw = (float) (Math.atan2(direction.z, direction.x) * (180.0D / Math.PI)) + 90.0F;
                float pitch = (float) -(Math.atan2(direction.y,
                        Math.sqrt(direction.x * direction.x + direction.z * direction.z))
                        * (180.0D / Math.PI));

                // moveTo synchronizes position, hitbox and rotation before the entity
                // is inserted into the world (setPosRaw through reflection did not).
                spear.moveTo(x, y, z, yaw, pitch);
                spear.getPersistentData().putBoolean(SCYLLA_CUSTOM_SPEAR_TAG, true);

                if (lightning) {
                    invoke(spear, "setAreaDamage", (float) configNumber("Scylla",
                            "LightningAreaDamage", damage));
                    invoke(spear, "setHpDamage", (float) configNumber("Scylla",
                            "StormHpDamage", 0.0D));
                    invoke(spear, "setAreaRadius", 2.0F);
                } else {
                    invoke(spear, "setTotalBounces", 8);
                }

                level.addFreshEntity(spear);
            } catch (Throwable throwable) {
                reportReflectionError("Scylla " + (lightning ? "lightning" : "water") + " spear", throwable);
            }
        }

        private static void strikeNearbyPlayers(ServerLevel level, LivingEntity boss, double radius) {
            double maxDistance = radius * radius;
            for (Player player : level.players()) {
                if (!player.isAlive() || player.isSpectator()
                        || player.distanceToSqr(boss) > maxDistance) {
                    continue;
                }

                LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
                if (bolt != null) {
                    bolt.moveTo(player.getX(), player.getY(), player.getZ());
                    level.addFreshEntity(bolt);
                }
            }
        }

        private static boolean isEnhanced(Entity entity, String expectedId) {
            if (entity == null) {
                return false;
            }
            boolean tagged = entity.getTags().contains(ENHANCED_TAG)
                    || entity.getPersistentData().getBoolean(ENHANCED_TAG);
            return tagged && expectedId.equals(
                    String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())));
        }
    }

    private static LivingEntity getTarget(LivingEntity entity) {
        if (entity instanceof Mob mob) {
            return mob.getTarget();
        }
        Object target = invoke(entity, "getTarget");
        return target instanceof LivingEntity living ? living : null;
    }

    private static void setTarget(Mob mob, LivingEntity target) {
        mob.setTarget(target);
    }

    private static boolean isEnhanced(Entity entity, String expectedId) {
        return Events.isEnhanced(entity, expectedId);
    }

    private static double configNumber(String group, String key, double fallback) {
        String cacheKey = group + "." + key;
        Double cached = CONFIG_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        double result = fallback;
        try {
            Class<?> configClass = Class.forName("com.github.L_Ender.cataclysm.config.CMCommonConfig");
            Class<?> groupClass = null;
            for (Class<?> nested : configClass.getDeclaredClasses()) {
                if (nested.getSimpleName().equals(group)) {
                    groupClass = nested;
                    break;
                }
            }
            if (groupClass != null) {
                Field valueField = findField(groupClass, key);
                if (valueField != null) {
                    valueField.setAccessible(true);
                    Object value = valueField.get(null);
                    if (value instanceof Number number) {
                        result = number.doubleValue();
                    }
                }
            }
        } catch (Throwable throwable) {
            reportReflectionError("Config read " + cacheKey, throwable);
        }

        CONFIG_CACHE.put(cacheKey, result);
        return result;
    }

    private static Object readField(Object target, String name) {
        if (target == null) {
            return null;
        }
        Field field = findField(target.getClass(), name);
        if (field == null) {
            return null;
        }
        try {
            field.setAccessible(true);
            return field.get(target);
        } catch (Throwable throwable) {
            reportReflectionError("Read field " + name, throwable);
            return null;
        }
    }

    private static boolean setIntField(Object target, String name, int value) {
        if (target == null) {
            return false;
        }
        Field field = findField(target.getClass(), name);
        if (field == null) {
            return false;
        }
        try {
            field.setAccessible(true);
            field.setInt(target, value);
            return true;
        } catch (Throwable throwable) {
            reportReflectionError("Write field " + name, throwable);
            return false;
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static Object invoke(Object target, String name, Object... args) {
        if (target == null) {
            return null;
        }

        Method method = findMethod(target.getClass(), name, args);
        if (method == null) {
            return null;
        }

        try {
            method.setAccessible(true);
            return method.invoke(target, args);
        } catch (Throwable throwable) {
            reportReflectionError("Invoke " + target.getClass().getSimpleName() + "." + name, throwable);
            return null;
        }
    }

    private static Method findMethod(Class<?> type, String name, Object... args) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.getParameterCount() != args.length) {
                    continue;
                }
                Class<?>[] parameters = method.getParameterTypes();
                boolean matches = true;
                for (int i = 0; i < parameters.length; i++) {
                    if (!compatible(parameters[i], args[i])) {
                        matches = false;
                        break;
                    }
                }
                if (matches) {
                    return method;
                }
            }
        }

        for (Method method : type.getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) {
                continue;
            }
            Class<?>[] parameters = method.getParameterTypes();
            boolean matches = true;
            for (int i = 0; i < parameters.length; i++) {
                if (!compatible(parameters[i], args[i])) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return method;
            }
        }
        return null;
    }

    private static boolean compatible(Class<?> parameter, Object argument) {
        if (argument == null) {
            return !parameter.isPrimitive();
        }
        if (parameter.isInstance(argument)) {
            return true;
        }
        if (!parameter.isPrimitive()) {
            return false;
        }
        return (parameter == int.class && argument instanceof Integer)
                || (parameter == long.class && argument instanceof Long)
                || (parameter == float.class && argument instanceof Float)
                || (parameter == double.class && argument instanceof Double)
                || (parameter == boolean.class && argument instanceof Boolean)
                || (parameter == byte.class && argument instanceof Byte)
                || (parameter == short.class && argument instanceof Short)
                || (parameter == char.class && argument instanceof Character);
    }

    private static int getInt(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static float getFloat(Object value, float fallback) {
        return value instanceof Number number ? number.floatValue() : fallback;
    }

    private static void reportReflectionError(String key, Throwable throwable) {
        if (REPORTED_REFLECTION_ERRORS.add(key)) {
            LOGGER.error("[Cataclysm Boss Enhancement] " + key, throwable);
        }
    }

    private static final class MaledictusUltimateWave {
        private final double x;
        private final double y;
        private final double z;
        private final long startedAt;
        private final Set<UUID> hitTargets = new HashSet<>();

        private MaledictusUltimateWave(double x, double y, double z, long startedAt) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.startedAt = startedAt;
        }
    }

    private static final class HalberdLine {
        private final double originX;
        private final double originZ;
        private final double yaw;
        private int nextDistance = 1;
        private long nextSpawnAt;

        private HalberdLine(double originX, double originZ, double yaw, long gameTime) {
            this.originX = originX;
            this.originZ = originZ;
            this.yaw = yaw;
            this.nextSpawnAt = gameTime;
        }
    }

    private static final class ScyllaLightningFan {
        private final double originX;
        private final double originZ;
        private final double minY;
        private final double maxY;
        private final double forwardAngle;
        private int nextDistance = 1;
        private long nextSpawnAt;

        private ScyllaLightningFan(double originX, double originZ, double minY, double maxY,
                                   double forwardAngle, long nextSpawnAt) {
            this.originX = originX;
            this.originZ = originZ;
            this.minY = minY;
            this.maxY = maxY;
            this.forwardAngle = forwardAngle;
            this.nextSpawnAt = nextSpawnAt;
        }
    }

    private static final class GrabAxeSequence {
        private final double originX;
        private final double originZ;
        private final double originY;
        private int nextDistance = 1;
        private long nextSpawnAt;

        private GrabAxeSequence(double originX, double originZ, double originY, long gameTime) {
            this.originX = originX;
            this.originZ = originZ;
            this.originY = originY;
            this.nextSpawnAt = gameTime;
        }
    }

    private static final class GrabSequence {
        private final Set<UUID> visited = new HashSet<>();
        private UUID currentTarget;
        private boolean succeeded;
        private boolean failed;
    }
}
