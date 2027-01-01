package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingTickEvent;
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

    private static final int CRATER_LIFETIME_TICKS = 40 * 20;
    private static final int GROUND_PILLAR_LIFETIME_TICKS = 60 * 20;
    private static final long PILLAR_PULSE_INTERVAL_TICKS = 4L;
    private static final long GROUND_PILLAR_PULSE_INTERVAL_TICKS = 6L;
    private static final float GROUND_PILLAR_FIXED_DAMAGE = 2.0F;
    private static final ResourceLocation FLAME_JET_PARTICLE_ID = new ResourceLocation("cataclysm", "flame_jet");
    private static final Map<UUID, CraterField> CRATERS = new HashMap<>();
    private static final Map<UUID, Long> TRACKED_FLAME_JETS = new HashMap<>();
    private static final Map<UUID, ChargeJetSequence> CHARGE_JET_SEQUENCES = new HashMap<>();
    private static final Map<UUID, GroundJetSequence> GROUND_JET_SEQUENCES = new HashMap<>();
    private static final Map<UUID, EightDirectionSequence> EIGHT_DIRECTION_SEQUENCES = new HashMap<>();
    private static final Map<UUID, Long> NEXT_PLAYER_JET_AT = new HashMap<>();
    private static final Map<UUID, RadialFireWave> RADIAL_FIRE_WAVES = new HashMap<>();
    private static final Map<UUID, ExpandingShockwaveSequence> EXPANDING_SHOCKWAVES = new HashMap<>();
    private static final Map<UUID, Long> NATIVE_CIRCLE_JET_SUPPRESS_UNTIL = new HashMap<>();
    private static final Map<UUID, Long> PENDING_FIRE_TARGETS = new HashMap<>();
    private static final Map<UUID, Long> FIXED_PILLAR_DAMAGE_TICKS = new HashMap<>();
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

        // State 3 is the ground-impact beat: retain the fissures and add ten fixed flame pillars.
        if (state == 3 && attackTick == 19) {
            spawnForwardFissures(level, boss, 6.0D, 0.18F);
            beginGroundJetSequence(level, boss, gameTime);
            beginExpandingShockwave(boss, gameTime);
        }

        // State 9's native CircleFlameJet creates the old circular/spiral eruption.
        // Replace those entities with eight straight ground lanes reaching 10 blocks.
        if (state == 9 && attackTick == 9) {
            createPersistentCrater(level, boss);
            beginEightDirectionFlames(boss, gameTime);
            NATIVE_CIRCLE_JET_SUPPRESS_UNTIL.put(boss.getUUID(), gameTime + 220L);
        }
        Long suppressUntil = NATIVE_CIRCLE_JET_SUPPRESS_UNTIL.get(boss.getUUID());
        if (suppressUntil != null && gameTime <= suppressUntil) {
            removeNativeCircleJets(level, boss);
        } else if (suppressUntil != null) {
            NATIVE_CIRCLE_JET_SUPPRESS_UNTIL.remove(boss.getUUID());
        }

        // State 8 is the shoulder-check charge. Lay a continuous flame trail along its path.
        if (state == 8 && attackTick == 22 && !CHARGE_JET_SEQUENCES.containsKey(boss.getUUID())) {
            beginChargeJetSequence(boss, gameTime);
        }
        processChargeJetSequence(level, boss, gameTime, state, attackTick);
        processGroundJetSequence(level, boss, gameTime);
        processExpandingShockwave(level, boss, gameTime);
        processEightDirectionFlames(level, boss, gameTime);
        updatePlayerPositionJets(level, boss, gameTime);
        processRadialFireWave(level, boss, gameTime);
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
                double groundY = groundHeight(level, x, z, boss.getY() + 2.0D);

                level.sendParticles(ParticleTypes.LAVA,
                        x, groundY + 0.12D, z, 3, 0.18D, 0.04D, 0.18D, 0.0D);
                spawnFlamePillarParticle(level, x, groundY + 0.08D, z);

                damagePoint(level, boss, x, groundY, z, 0.85D,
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
            double groundY = groundHeight(level, x, z, boss.getY() + 2.0D);

            spawnFlamePillarParticle(level, x, groundY, z);
        }

        damageRing(level, boss, radius, 1.15D, damageScale, fireSeconds);
    }

    private static void beginExpandingShockwave(LivingEntity boss, long gameTime) {
        EXPANDING_SHOCKWAVES.put(boss.getUUID(), new ExpandingShockwaveSequence(gameTime));
    }

    private static void processExpandingShockwave(ServerLevel level, LivingEntity boss, long gameTime) {
        ExpandingShockwaveSequence sequence = EXPANDING_SHOCKWAVES.get(boss.getUUID());
        if (sequence == null || gameTime < sequence.nextPulseAt) {
            return;
        }

        // Five evenly spaced stages expand from 5 to 25 blocks in radius (50-block diameter).
        double radius = (sequence.stage + 1) * 5.0D;
        spawnShockwave(level, boss, radius, 0.22F, 15);
        sequence.stage++;
        if (sequence.stage >= 5) {
            EXPANDING_SHOCKWAVES.remove(boss.getUUID());
        } else {
            sequence.nextPulseAt = gameTime + 8L;
        }
    }

    private static void createPersistentCrater(ServerLevel level, LivingEntity boss) {
        List<CraterPoint> points = new ArrayList<>(5);

        // Five persistent pillars form a compact plus: one center and four cardinal arms.
        double[][] offsets = {
                {0.0D, 0.0D}, {0.0D, -1.0D}, {0.0D, 1.0D},
                {-1.0D, 0.0D}, {1.0D, 0.0D}
        };
        for (double[] offset : offsets) {
            double x = boss.getX() + offset[0];
            double z = boss.getZ() + offset[1];
            double groundY = groundHeight(level, x, z, boss.getY() + 2.0D);
            points.add(new CraterPoint(x, groundY, z));

            level.sendParticles(ParticleTypes.LAVA,
                    x, groundY + 0.25D, z, 4, 0.22D, 0.18D, 0.22D, 0.0D);
            spawnFlamePillarParticle(level, x, groundY, z);
            level.sendParticles(ParticleTypes.SMOKE,
                    x, groundY + 0.65D, z, 2, 0.18D, 0.25D, 0.18D, 0.01D);
        }

        long now = level.getGameTime();
        CRATERS.put(boss.getUUID(), new CraterField(now, now + CRATER_LIFETIME_TICKS, points));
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
        float repeatDamage = (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.45D);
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

            Long lastDamageAt = field.lastDamageAt.get(playerId);
            if (lastDamageAt == null || gameTime - lastDamageAt >= PILLAR_PULSE_INTERVAL_TICKS) {
                // The field is designed to hit every 4 ticks, so do not let vanilla hurt-resistance
                // frames silently turn the requested 0.2-second cadence into a much slower one.
                resetInvulnerableTime(player);
                if (player.hurt(boss.damageSources().mobAttack(boss), repeatDamage)) {
                    field.lastDamageAt.put(playerId, gameTime);
                    player.setSecondsOnFire(3);
                }
            }
        }

        field.playersInside.retainAll(playersInsideNow);
        field.playersInside.addAll(playersInsideNow);
        field.lastDamageAt.keySet().retainAll(playersInsideNow);

        // Low-frequency ground particles make the crater visibly persist without placing or changing blocks.
        if ((gameTime - field.createdAt) % 10L == 0L) {
            for (CraterPoint point : field.points) {
                spawnFlamePillarParticle(level, point.x, point.y, point.z);
                level.sendParticles(ParticleTypes.SMOKE,
                        point.x, point.y + 0.15D, point.z, 1, 0.06D, 0.02D, 0.06D, 0.0D);
            }
        }
    }

    private static boolean isInsideCrater(Player player, List<CraterPoint> points) {
        AABB bounds = player.getBoundingBox();
        for (CraterPoint point : points) {
            if (bounds.maxY < point.y - 0.15D || bounds.minY > point.y + 3.55D) {
                continue;
            }
            double dx = player.getX() - point.x;
            double dz = player.getZ() - point.z;
            if (dx * dx + dz * dz <= 1.0D * 1.0D) {
                return true;
            }
        }
        return false;
    }

    private static void beginChargeJetSequence(LivingEntity boss, long gameTime) {
        CHARGE_JET_SEQUENCES.put(boss.getUUID(), new ChargeJetSequence(gameTime));
    }

    private static void processChargeJetSequence(ServerLevel level, LivingEntity boss,
                                                  long gameTime, int state, int attackTick) {
        UUID id = boss.getUUID();
        boolean charging = state == 8 && attackTick >= 22;
        ChargeJetSequence sequence = CHARGE_JET_SEQUENCES.get(id);
        if (sequence == null && charging) {
            beginChargeJetSequence(boss, gameTime);
            sequence = CHARGE_JET_SEQUENCES.get(id);
        }
        if (sequence == null) {
            return;
        }

        // Stop immediately when the charge animation ends; do not let queued rows
        // continue creating flame pillars after the boss has finished charging.
        if (!charging) {
            CHARGE_JET_SEQUENCES.remove(id);
            return;
        }

        // Add a single flame pillar on each side every 0.3 seconds while charging.
        if (gameTime >= sequence.nextWaveAt) {
            double bodyYaw = Math.toRadians(readBodyYaw(boss));
            sequence.waves.add(new ChargeJetWave(
                    boss.getX(), boss.getZ(),
                    Math.cos(bodyYaw), Math.sin(bodyYaw),
                    (float) (bodyYaw + Math.PI / 2.0D),
                    readFlameJetDamage(boss), gameTime));
            sequence.nextWaveAt = gameTime + 6L;
        }

        Iterator<ChargeJetWave> waves = sequence.waves.iterator();
        while (waves.hasNext()) {
            ChargeJetWave wave = waves.next();
            if (gameTime < wave.nextSpawnAt) {
                continue;
            }

            int distance = wave.nextDistance;
            for (int side : new int[]{-1, 1}) {
                double x = wave.originX + wave.sideX * distance * side;
                double z = wave.originZ + wave.sideZ * distance * side;
                double groundY = groundHeight(level, x, z, boss.getY() + 2.0D);
                spawnFlameJet(level, boss, x, groundY, z,
                        wave.forwardYaw, wave.damage, gameTime);
            }

            wave.nextDistance++;
            wave.nextSpawnAt = gameTime + 2L; // 0.1 seconds between adjacent columns
            if (wave.nextDistance > 15) {
                waves.remove();
            }
        }

        // Do not truncate the last rows just because the charge animation has ended.
        if (!charging && sequence.waves.isEmpty()) {
            CHARGE_JET_SEQUENCES.remove(id);
        }
    }

    private static void beginGroundJetSequence(ServerLevel level, LivingEntity boss, long gameTime) {
        java.util.concurrent.ThreadLocalRandom random = java.util.concurrent.ThreadLocalRandom.current();
        double centerAngle = random.nextDouble(Math.PI * 2.0D);
        // Keep the whole five-pillar plus inside the 10-block radius:
        // the outer arms are one block from the center, so the random center
        // is selected within radius 9.
        double centerRadius = Math.sqrt(random.nextDouble()) * 9.0D;
        double centerX = boss.getX() + Math.cos(centerAngle) * centerRadius;
        double centerZ = boss.getZ() + Math.sin(centerAngle) * centerRadius;

        // Five fixed pillars form a plus: center, north, south, west and east.
        // Keep the plus aligned to the world axes so its shape remains recognizable.
        double[][] offsets = {
                {0.0D, 0.0D}, {0.0D, -1.0D}, {0.0D, 1.0D},
                {-1.0D, 0.0D}, {1.0D, 0.0D}
        };
        List<JetPosition> positions = new ArrayList<>(5);
        for (double[] offset : offsets) {
            double x = centerX + offset[0];
            double z = centerZ + offset[1];
            positions.add(new JetPosition(x,
                    groundHeight(level, x, z, boss.getY() + 2.0D), z, (float) centerAngle));
        }

        GROUND_JET_SEQUENCES.put(boss.getUUID(),
                new GroundJetSequence(positions,
                        gameTime + GROUND_PILLAR_LIFETIME_TICKS, gameTime));
    }

    private static void processGroundJetSequence(ServerLevel level, LivingEntity boss, long gameTime) {
        GroundJetSequence sequence = GROUND_JET_SEQUENCES.get(boss.getUUID());
        if (sequence == null) {
            return;
        }
        if (gameTime >= sequence.expiresAt) {
            GROUND_JET_SEQUENCES.remove(boss.getUUID());
            return;
        }
        if (gameTime < sequence.nextPulseAt) {
            return;
        }

        // Each of the five pillars gets its own circular hitbox check.
        // A shared set prevents overlapping columns from stacking damage on one pulse.
        Set<UUID> damagedThisPulse = new HashSet<>();
        for (JetPosition position : sequence.positions) {
            spawnFlamePillarParticle(level, position.x, position.y, position.z);
            damagePersistentPillar(level, boss, position.x, position.y, position.z,
                    damagedThisPulse);
        }
        sequence.nextPulseAt = gameTime + GROUND_PILLAR_PULSE_INTERVAL_TICKS;
    }

    private static void updatePlayerPositionJets(ServerLevel level, LivingEntity boss, long gameTime) {
        UUID id = boss.getUUID();
        if (boss.getHealth() > boss.getMaxHealth() * 0.50F) {
            NEXT_PLAYER_JET_AT.remove(id);
            RADIAL_FIRE_WAVES.remove(id);
            return;
        }

        Long next = NEXT_PLAYER_JET_AT.get(id);
        if (next == null) {
            NEXT_PLAYER_JET_AT.put(id, gameTime + 400L);
            return;
        }
        if (gameTime >= next) {
            RADIAL_FIRE_WAVES.put(id,
                    new RadialFireWave(boss.getX(), boss.getY(), boss.getZ(), gameTime));
            NEXT_PLAYER_JET_AT.put(id, gameTime + 400L);
        }
    }

    private static void processRadialFireWave(ServerLevel level, LivingEntity boss, long gameTime) {
        RadialFireWave wave = RADIAL_FIRE_WAVES.get(boss.getUUID());
        if (wave == null) {
            return;
        }

        double radius = Math.min(10.0D, (gameTime - wave.startedAt) * 1.0D);
        if (radius > 0.0D) {
            int points = Math.max(16, (int) (radius * 10.0D));
            for (int i = 0; i < points; i++) {
                double angle = Math.PI * 2.0D * i / points;
                double x = wave.x + Math.cos(angle) * radius;
                double z = wave.z + Math.sin(angle) * radius;
                double y = groundHeight(level, x, z, wave.y + 2.0D);
                level.sendParticles(ParticleTypes.FLAME, x, y + 0.12D, z,
                        2, 0.08D, 0.04D, 0.08D, 0.005D);
                if (i % 3 == 0) {
                    level.sendParticles(ParticleTypes.SMOKE, x, y + 0.2D, z,
                            1, 0.05D, 0.05D, 0.05D, 0.002D);
                }
            }
        }

        for (Player player : level.players()) {
            if (!player.isAlive() || player.isSpectator() || wave.ignited.contains(player.getUUID())) {
                continue;
            }
            double dx = player.getX() - wave.x;
            double dz = player.getZ() - wave.z;
            double distance = Math.sqrt(dx * dx + dz * dz);
            if (distance <= radius + 0.75D && distance <= 10.0D) {
                player.setSecondsOnFire(10);
                wave.ignited.add(player.getUUID());
            }
        }

        if (radius >= 10.0D) {
            RADIAL_FIRE_WAVES.remove(boss.getUUID());
        }
    }

    private static void beginEightDirectionFlames(LivingEntity boss, long gameTime) {
        EIGHT_DIRECTION_SEQUENCES.put(boss.getUUID(),
                new EightDirectionSequence(boss.getX(), boss.getZ(), gameTime));
    }

    private static void processEightDirectionFlames(ServerLevel level, LivingEntity boss, long gameTime) {
        EightDirectionSequence sequence = EIGHT_DIRECTION_SEQUENCES.get(boss.getUUID());
        if (sequence == null || gameTime < sequence.nextSpawnAt) {
            return;
        }

        // Each direction forms a moving ">" arrowhead: one leading pillar and
        // two rear diagonal pillars. The point advances from the boss outward.
        for (int direction = 0; direction < 8; direction++) {
            double angle = direction * Math.PI / 4.0D;
            double dirX = Math.cos(angle);
            double dirZ = Math.sin(angle);
            double sideX = -dirZ;
            double sideZ = dirX;

            double[][] offsets = {
                    {sequence.nextDistance + 1.0D, 0.0D},
                    {sequence.nextDistance, -0.85D},
                    {sequence.nextDistance, 0.85D}
            };
            for (double[] offset : offsets) {
                double x = sequence.originX + dirX * offset[0] + sideX * offset[1];
                double z = sequence.originZ + dirZ * offset[0] + sideZ * offset[1];
                double groundY = groundHeight(level, x, z, boss.getY() + 2.0D);
                spawnFlamePillarParticle(level, x, groundY, z);
                damagePoint(level, boss, x, groundY, z, 1.15D,
                        0.28F, 10, sequence.damagedTargets);
            }
        }

        sequence.nextDistance++;
        sequence.nextSpawnAt = gameTime + 4L; // 0.2 seconds, near to far
        if (sequence.nextDistance > 9) {
            EIGHT_DIRECTION_SEQUENCES.remove(boss.getUUID());
        }
    }

    private static double groundHeight(ServerLevel level, double x, double z, double referenceY) {
        // Search down from the attack's local height instead of using a world-column heightmap.
        // A heightmap can select the cave roof when the attack is happening underground.
        BlockPos column = BlockPos.containing(x, 0.0D, z);
        // Match Cataclysm's native spawnJet search: begin at its supplied maxY,
        // not several blocks above it, where an overhead ledge could be mistaken for the floor.
        int startY = Math.min(level.getMaxBuildHeight() - 1,
                net.minecraft.util.Mth.floor(referenceY));
        int minY = Math.max(level.getMinBuildHeight(), startY - 48);

        for (int y = startY; y >= minY; y--) {
            BlockPos supportPos = new BlockPos(column.getX(), y, column.getZ());
            var support = level.getBlockState(supportPos);
            if (!support.isFaceSturdy(level, supportPos, net.minecraft.core.Direction.UP)) {
                continue;
            }

            double surfaceOffset = support.getCollisionShape(level, supportPos)
                    .max(net.minecraft.core.Direction.Axis.Y);
            if (surfaceOffset > 0.0D) {
                return y + surfaceOffset + 0.025D;
            }
        }

        // If no floor is found nearby, keep the effect at the attack's local height
        // rather than incorrectly placing it on a distant roof or upper terrain surface.
        return Math.max(level.getMinBuildHeight() + 1.0D, referenceY);
    }

    private static void spawnFlamePillarParticle(ServerLevel level, double x, double y, double z) {
        try {
            var particle = BuiltInRegistries.PARTICLE_TYPE.get(FLAME_JET_PARTICLE_ID);
            if (particle instanceof SimpleParticleType simple) {
                // Raise the visual origin one block so the pillar emerges from the floor.
                level.sendParticles(simple, x, y + 1.05D, z, 1,
                        0.0D, 0.0D, 0.0D, 0.0D);
            } else {
                reportOnce("flame-jet-particle-type",
                        new IllegalStateException("cataclysm:flame_jet particle is not registered as a SimpleParticleType"));
            }
        } catch (Throwable throwable) {
            reportOnce("flame-jet-particle-lookup", throwable);
        }
    }

    private static void removeNativeCircleJets(ServerLevel level, LivingEntity boss) {
        AABB area = boss.getBoundingBox().inflate(22.0D, 5.0D, 22.0D);
        for (Entity entity : level.getEntitiesOfClass(Entity.class, area)) {
            if (!isFlameJet(entity) || TRACKED_FLAME_JETS.containsKey(entity.getUUID())) {
                continue;
            }
            if (invoke(entity, "getCaster") == boss) {
                entity.discard();
            }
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

            // Cataclysm's Flame_Jet origin sits one block below the visible ground pillar.
            Object instance = constructor.newInstance(
                    level, x, y + 1.0D, z, rotation, 0, (float) damage, boss);

            if (instance instanceof Entity jet && level.addFreshEntity(jet)) {
                // Tracked custom jets get the ten-second ignition treatment on hit.
                TRACKED_FLAME_JETS.put(jet.getUUID(), gameTime + 200L);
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
        // Flame_Jet_Entity's native damage column reaches about 3.5 blocks above its base.
        // Match that vertical reach and keep the lower edge close to the actual ground surface.
        AABB area = new AABB(
                x - radius, y - 0.15D, z - radius,
                x + radius, y + 3.55D, z + radius);
        float damage = (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) * damageScale);

        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area)) {
            if (target == boss || !target.isAlive() || boss.isAlliedTo(target)
                    || damagedTargets.contains(target.getUUID())) {
                continue;
            }
            AABB bounds = target.getBoundingBox();
            double nearestX = Math.max(bounds.minX, Math.min(x, bounds.maxX));
            double nearestZ = Math.max(bounds.minZ, Math.min(z, bounds.maxZ));
            double dx = nearestX - x;
            double dz = nearestZ - z;
            if (dx * dx + dz * dz > radius * radius) {
                continue;
            }
            resetInvulnerableTime(target);
            if (target.hurt(boss.damageSources().mobAttack(boss), damage)) {
                damagedTargets.add(target.getUUID());
                if (fireSeconds > 0) {
                    target.setSecondsOnFire(fireSeconds);
                }
            }
        }
    }

    private static void damagePersistentPillar(ServerLevel level, LivingEntity boss,
                                                  double x, double y, double z,
                                                  Set<UUID> damagedThisPulse) {
        // Each column has a one-block horizontal radius and the same vertical
        // reach as the visible Cataclysm flame jet.
        AABB area = new AABB(x - 1.0D, y - 0.15D, z - 1.0D,
                x + 1.0D, y + 3.55D, z + 1.0D);
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area)) {
            if (target == boss || !target.isAlive() || boss.isAlliedTo(target)
                    || damagedThisPulse.contains(target.getUUID())) {
                continue;
            }

            AABB bounds = target.getBoundingBox();
            double nearestX = Math.max(bounds.minX, Math.min(x, bounds.maxX));
            double nearestZ = Math.max(bounds.minZ, Math.min(z, bounds.maxZ));
            double dx = nearestX - x;
            double dz = nearestZ - z;
            if (dx * dx + dz * dz > 1.0D) {
                continue;
            }

            damagedThisPulse.add(target.getUUID());
            resetInvulnerableTime(target);
            FIXED_PILLAR_DAMAGE_TICKS.put(target.getUUID(), level.getGameTime());
            if (!target.hurt(boss.damageSources().mobAttack(boss), GROUND_PILLAR_FIXED_DAMAGE)) {
                FIXED_PILLAR_DAMAGE_TICKS.remove(target.getUUID());
            }
        }
    }

    private static void resetInvulnerableTime(LivingEntity target) {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField("invulnerableTime");
                field.setAccessible(true);
                field.setInt(target, 0);
                return;
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable throwable) {
                reportOnce("reset-invulnerable-time", throwable);
                return;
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
            if (distance >= inner && distance <= radius + thickness) {
                resetInvulnerableTime(target);
                if (target.hurt(boss.damageSources().mobAttack(boss), damage)
                        && fireSeconds > 0) {
                    target.setSecondsOnFire(fireSeconds);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onLivingDamage(LivingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        Long fixedPillarTick = FIXED_PILLAR_DAMAGE_TICKS.get(victim.getUUID());
        if (fixedPillarTick != null) {
            if (fixedPillarTick.longValue() == victim.level().getGameTime()) {
                // LivingDamageEvent is post-mitigation; force exactly one heart.
                event.setAmount(GROUND_PILLAR_FIXED_DAMAGE);
            }
            FIXED_PILLAR_DAMAGE_TICKS.remove(victim.getUUID());
        }

        if (event.getSource().is(DamageTypeTags.IS_FIRE)) {
            AABB nearby = victim.getBoundingBox().inflate(30.0D);
            boolean nearEnhancedBoss = victim.level().getEntitiesOfClass(
                    LivingEntity.class, nearby,
                    boss -> isEnhancedBoss(boss) && boss.distanceToSqr(victim) <= 30.0D * 30.0D
            ).size() > 0;
            if (nearEnhancedBoss) {
                // LivingDamageEvent is post-mitigation: force the final fire damage to one health point.
                event.setAmount(1.0F);
            }
        }

        Entity direct = event.getSource().getDirectEntity();
        if (!isFlameJet(direct) || !TRACKED_FLAME_JETS.containsKey(direct.getUUID())) {
            return;
        }
        Object caster = invoke(direct, "getCaster");
        if (caster instanceof LivingEntity boss && isEnhancedBoss(boss)) {
            // Flame_Jet_Entity applies its native five-second burn after hurt() returns.
            // Reapply ten seconds on the target's next tick so the native call cannot overwrite it.
            PENDING_FIRE_TARGETS.put(event.getEntity().getUUID(), boss.level().getGameTime() + 2L);
        }
    }

    @SubscribeEvent
    public static void onPendingFireTargetTick(LivingTickEvent event) {
        LivingEntity target = event.getEntity();
        if (!(target.level() instanceof ServerLevel level)) {
            return;
        }
        Long expiry = PENDING_FIRE_TARGETS.remove(target.getUUID());
        if (expiry != null && level.getGameTime() <= expiry && target.isAlive()) {
            target.setSecondsOnFire(10);
        }
    }

    @SubscribeEvent
    public static void suppressNativeCircleJetDamage(LivingHurtEvent event) {
        Entity direct = event.getSource().getDirectEntity();
        if (!isFlameJet(direct) || TRACKED_FLAME_JETS.containsKey(direct.getUUID())) {
            return;
        }
        Object caster = invoke(direct, "getCaster");
        if (!(caster instanceof LivingEntity boss) || !isEnhancedBoss(boss)) {
            return;
        }
        Long until = NATIVE_CIRCLE_JET_SUPPRESS_UNTIL.get(boss.getUUID());
        if (until != null && boss.level().getGameTime() <= until) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onBossDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (isEnhancedBoss(entity)) {
            UUID id = entity.getUUID();
            CRATERS.remove(id);
            CHARGE_JET_SEQUENCES.remove(id);
            GROUND_JET_SEQUENCES.remove(id);
            EIGHT_DIRECTION_SEQUENCES.remove(id);
            EXPANDING_SHOCKWAVES.remove(id);
            NEXT_PLAYER_JET_AT.remove(id);
            NATIVE_CIRCLE_JET_SUPPRESS_UNTIL.remove(id);
            FIXED_PILLAR_DAMAGE_TICKS.remove(id);
        }
    }

    private static void removeExpiredJets(long gameTime) {
        Iterator<Map.Entry<UUID, Long>> iterator = TRACKED_FLAME_JETS.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getValue() < gameTime) {
                iterator.remove();
            }
        }
        PENDING_FIRE_TARGETS.entrySet().removeIf(entry -> entry.getValue() < gameTime);
    }

    private static boolean isFlameJet(Entity entity) {
        return entity != null && (entity.getClass().getName().equals(FLAME_JET_CLASS)
                || entity.getClass().getSimpleName().equals("Flame_Jet_Entity"));
    }

    private static boolean isEnhancedBoss(Entity entity) {
        if (entity == null || !(entity.getTags().contains(ENHANCED_TAG)
                || entity.getPersistentData().getBoolean(ENHANCED_TAG))) {
            return false;
        }
        var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return key != null && BOSS_ID.equals(key.toString());
    }

    private static Object invoke(Object object, String methodName) {
        if (object == null) {
            return null;
        }
        try {
            Method method = object.getClass().getMethod(methodName);
            method.setAccessible(true);
            return method.invoke(object);
        } catch (Throwable throwable) {
            reportOnce("invoke-method-" + methodName, throwable);
            return null;
        }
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

    private static final class ChargeJetSequence {
        private final List<ChargeJetWave> waves = new ArrayList<>();
        private long nextWaveAt;

        private ChargeJetSequence(long gameTime) {
            this.nextWaveAt = gameTime;
        }
    }

    private static final class ChargeJetWave {
        private final double originX;
        private final double originZ;
        private final double sideX;
        private final double sideZ;
        private final float forwardYaw;
        private final double damage;
        private int nextDistance = 1;
        private long nextSpawnAt;

        private ChargeJetWave(double originX, double originZ, double sideX, double sideZ,
                              float forwardYaw, double damage, long gameTime) {
            this.originX = originX;
            this.originZ = originZ;
            this.sideX = sideX;
            this.sideZ = sideZ;
            this.forwardYaw = forwardYaw;
            this.damage = damage;
            this.nextSpawnAt = gameTime;
        }
    }

    private static final class EightDirectionSequence {
        private final double originX;
        private final double originZ;
        private final Set<UUID> damagedTargets = new HashSet<>();
        private int nextDistance = 1;
        private long nextSpawnAt;

        private EightDirectionSequence(double originX, double originZ, long gameTime) {
            this.originX = originX;
            this.originZ = originZ;
            this.nextSpawnAt = gameTime;
        }
    }

    private static final class ExpandingShockwaveSequence {
        private int stage;
        private long nextPulseAt;

        private ExpandingShockwaveSequence(long gameTime) {
            this.nextPulseAt = gameTime;
        }
    }

    private static final class RadialFireWave {
        private final double x;
        private final double y;
        private final double z;
        private final long startedAt;
        private final Set<UUID> ignited = new HashSet<>();

        private RadialFireWave(double x, double y, double z, long startedAt) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.startedAt = startedAt;
        }
    }

    private static final class GroundJetSequence {
        private final List<JetPosition> positions;
        private final long expiresAt;
        private long nextPulseAt;

        private GroundJetSequence(List<JetPosition> positions, long expiresAt, long gameTime) {
            this.positions = positions;
            this.expiresAt = expiresAt;
            this.nextPulseAt = gameTime;
        }
    }

    private static final class JetPosition {
        private final double x;
        private final double y;
        private final double z;
        private final float rotation;

        private JetPosition(double x, double y, double z, float rotation) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.rotation = rotation;
        }
    }

    private static final class CraterField {
        private final long createdAt;
        private final long expiresAt;
        private final List<CraterPoint> points;
        private final Set<UUID> playersInside = new HashSet<>();
        private final Map<UUID, Long> lastDamageAt = new HashMap<>();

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
