package dev.kaiyan.boss2;

import com.mojang.logging.LogUtils;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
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

    private static final String SCYLLA_ANCHOR =
            "com.github.L_Ender.cataclysm.entity.InternalAnimationMonster.IABossMonsters.Scylla.Scylla_Ceraunus_Entity";
    private static final String SCYLLA_WATER_SPEAR =
            "com.github.L_Ender.cataclysm.entity.projectile.Water_Spear_Entity";
    private static final String SCYLLA_LIGHTNING_SPEAR =
            "com.github.L_Ender.cataclysm.entity.projectile.Lightning_Spear_Entity";
    private static final String SCYLLA_WAVE =
            "com.github.L_Ender.cataclysm.entity.effect.Wave_Entity";
    private static final String MALEDICTUS_ARROW =
            "com.github.L_Ender.cataclysm.entity.projectile.Phantom_Arrow_Entity";

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final DustParticleOptions RAGE_DUST =
            new DustParticleOptions(new Vector3f(0.98F, 0.015F, 0.025F), 1.35F);

    private static final Map<String, Double> CONFIG_CACHE = new HashMap<>();
    private static final Set<String> REPORTED_REFLECTION_ERRORS = new HashSet<>();

    private static final Map<UUID, Deque<HalberdLine>> HALBERD_LINES = new HashMap<>();
    private static final Map<UUID, String> LAST_MELEE_TRIGGER = new HashMap<>();
    private static final Map<UUID, String> LAST_BOW_TRIGGER = new HashMap<>();
    private static final Map<UUID, List<BowVolley>> BOW_VOLLEYS = new HashMap<>();
    private static final Map<UUID, ScyllaLeap> SCYLLA_LEAPS = new HashMap<>();
    private static final Map<UUID, ScyllaWaveSequence> SCYLLA_WAVE_SEQUENCES = new HashMap<>();
    private static final Map<UUID, Long> LAST_SCYLLA_CROSS_TRIGGER = new HashMap<>();
    private static final Map<UUID, GrabSequence> GRAB_SEQUENCES = new HashMap<>();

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
            }
        }

        @SubscribeEvent
        public static void onLivingHurt(LivingHurtEvent event) {
            Entity attacker = event.getSource().getEntity();
            Entity direct = event.getSource().getDirectEntity();

            if (attacker instanceof Projectile projectile && projectile.getOwner() != null) {
                attacker = projectile.getOwner();
            }
            if (attacker == null && direct instanceof Projectile projectile) {
                attacker = projectile.getOwner();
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

            // Cataclysm applies 20% per stack to direct Maledictus attacks,
            // 10% to phantom halberds, and 5% to phantom arrows.
            String directName = direct == null ? "" : direct.getClass().getSimpleName();
            double existingPerStack = 0.20D;
            if (directName.equals("Phantom_Halberd_Entity")) {
                existingPerStack = 0.10D;
            } else if (directName.equals("Phantom_Arrow_Entity")) {
                existingPerStack = 0.05D;
            }

            double existingMultiplier = 1.0D + existingPerStack * stacks;
            double requestedMultiplier = 1.0D + 0.30D * stacks;
            event.setAmount((float) (event.getAmount() * requestedMultiplier / existingMultiplier));
        }

        private static void runMaledictus(ServerLevel level, LivingEntity boss) {
            int state = getInt(invoke(boss, "getAttackState"), 0);
            int attackTick = getInt(readField(boss, "attackTicks"), 0);
            long gameTime = level.getGameTime();

            if (getInt(invoke(boss, "getRageMeter"), 0) >= 5 && boss.tickCount % 2 == 0) {
                drawRageAura(level, boss);
            }

            String meleeKey = (boss.tickCount - attackTick) + ":" + state + ":" + attackTick;
            if (isMaledictusMeleeFrame(state, attackTick)
                    && !meleeKey.equals(LAST_MELEE_TRIGGER.get(boss.getUUID()))) {
                LAST_MELEE_TRIGGER.put(boss.getUUID(), meleeKey);
                enqueueHalberdLine(boss, gameTime);
            }
            processHalberdLines(boss, gameTime);

            String bowKey = (boss.tickCount - attackTick) + ":" + state;
            if (((state == 2 && attackTick >= 29 && attackTick <= 30)
                    || (state == 3 && attackTick >= 50 && attackTick <= 51))
                    && !bowKey.equals(LAST_BOW_TRIGGER.get(boss.getUUID()))) {
                LAST_BOW_TRIGGER.put(boss.getUUID(), bowKey);
                LivingEntity target = getTarget(boss);
                if (target instanceof Player) {
                    List<BowVolley> schedules = BOW_VOLLEYS.computeIfAbsent(boss.getUUID(), ignored -> new ArrayList<>());
                    schedules.add(new BowVolley(target.getUUID(), state == 3, gameTime + 30L, 2));
                }
            }
            processBowVolleys(level, boss, gameTime);

            handleGrabSequence(level, boss, state, attackTick);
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

        private static void processBowVolleys(ServerLevel level, LivingEntity boss, long gameTime) {
            List<BowVolley> schedules = BOW_VOLLEYS.get(boss.getUUID());
            if (schedules == null || schedules.isEmpty()) {
                return;
            }

            Iterator<BowVolley> iterator = schedules.iterator();
            while (iterator.hasNext()) {
                BowVolley volley = iterator.next();
                if (gameTime < volley.nextAt) {
                    continue;
                }

                Entity found = level.getEntity(volley.target);
                if (found instanceof Player target && target.isAlive()) {
                    spawnMaledictusArrowVolley(level, boss, target, volley.airborne);
                }

                volley.remaining--;
                volley.nextAt += 30L; // 1.5 seconds between volleys
                if (volley.remaining <= 0) {
                    iterator.remove();
                }
            }

            if (schedules.isEmpty()) {
                BOW_VOLLEYS.remove(boss.getUUID());
            }
        }

        private static void spawnMaledictusArrowVolley(ServerLevel level, LivingEntity boss,
                                                        LivingEntity target, boolean airborne) {
            try {
                Class<?> arrowClass = Class.forName(MALEDICTUS_ARROW);
                Constructor<?> constructor = arrowClass.getConstructor(
                        Level.class, LivingEntity.class, LivingEntity.class);

                double baseDamage = configNumber("Maledictus", "PhantomArrowDamage",
                        boss.getAttributeValue(Attributes.ATTACK_DAMAGE));
                int rage = Math.max(0, Math.min(5, getInt(invoke(boss, "getRageMeter"), 0)));
                float damage = (float) (baseDamage + baseDamage * rage * 0.05D);
                double offset = Math.toRadians(airborne ? 9.0D : 6.0D);
                double velocity = airborne ? 1.5D : 1.8D;

                double dx = target.getX() - boss.getX();
                double dy = target.getY(0.3333333333333333D) - boss.getY();
                double dz = target.getZ() - boss.getZ();

                for (int i = 0; i < 4; i++) {
                    double angle = (i - 1.5D) * offset;
                    double x = dx * Math.cos(angle) + dz * Math.sin(angle);
                    double z = -dx * Math.sin(angle) + dz * Math.cos(angle);
                    double horizontal = Math.sqrt(x * x + z * z);

                    Entity arrow = (Entity) constructor.newInstance(level, boss, target);
                    invoke(arrow, "setBaseDamage", (double) damage);
                    invoke(arrow, "shoot", x, dy + horizontal * 0.15D, z, (float) velocity, 1.0F);
                    boss.playSound(SoundEvents.CROSSBOW_SHOOT, 1.0F,
                            1.0F / (boss.getRandom().nextFloat() * 0.4F + 0.8F));
                    level.addFreshEntity(arrow);
                }
            } catch (Throwable throwable) {
                reportReflectionError("Maledictus repeating bow volley", throwable);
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

        private static void drawRageAura(ServerLevel level, LivingEntity boss) {
            double radius = Math.max(1.05D, boss.getBbWidth() * 0.72D);
            double verticalRadius = Math.max(1.0D, boss.getBbHeight() * 0.62D);
            double centerY = boss.getY() + boss.getBbHeight() * 0.52D;
            double spin = boss.tickCount * 0.045D;

            // Two rotating vertical circles, crossing each other like an X.
            for (int ring = 0; ring < 2; ring++) {
                double yaw = spin + ring * (Math.PI / 2.0D);
                for (int i = 0; i < 32; i++) {
                    double angle = (Math.PI * 2.0D * i) / 32.0D;
                    double along = Math.cos(angle) * radius;
                    double x = boss.getX() + along * Math.cos(yaw);
                    double z = boss.getZ() + along * Math.sin(yaw);
                    double y = centerY + Math.sin(angle) * verticalRadius;
                    level.sendParticles(RAGE_DUST, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
                }
            }
        }

        private static void runScylla(ServerLevel level, LivingEntity boss) {
            int state = getInt(invoke(boss, "getAttackState"), 0);
            int attackTick = getInt(readField(boss, "attackTicks"), 0);
            long gameTime = level.getGameTime();

            // Remove the old extra three-anchor fan. The native pull-hook used by the leap
            // sequence is retained because the leap animation depends on it.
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

            // State 8 is Scylla's native wave attack. Replace its two spread volleys
            // with two full-circle volleys, twenty waves each, forty ticks apart.
            if (state == 8 && attackTick >= 35) {
                ScyllaWaveSequence sequence = SCYLLA_WAVE_SEQUENCES.get(boss.getUUID());
                if (sequence == null) {
                    spawnRadialScyllaWaves(level, boss, 20);
                    SCYLLA_WAVE_SEQUENCES.put(boss.getUUID(),
                            new ScyllaWaveSequence(gameTime + 40L));
                }
                // Cataclysm's native spread waves are created at ticks 35 and 41.
                // Remove only those native waves; custom radial waves carry a marker tag.
                discardNativeScyllaWaves(level, boss);
            }

            ScyllaWaveSequence waveSequence = SCYLLA_WAVE_SEQUENCES.get(boss.getUUID());
            if (waveSequence != null && gameTime >= waveSequence.secondVolleyAt) {
                spawnRadialScyllaWaves(level, boss, 20);
                SCYLLA_WAVE_SEQUENCES.remove(boss.getUUID());
            }

            if (boss.getHealth() <= boss.getMaxHealth() * 0.50F
                    && isScyllaBasicAttackFrame(state, attackTick)
                    && LAST_SCYLLA_CROSS_TRIGGER.getOrDefault(boss.getUUID(), Long.MIN_VALUE) != gameTime) {
                LAST_SCYLLA_CROSS_TRIGGER.put(boss.getUUID(), gameTime);
                spawnScyllaCrossLightning(boss);
            }

            handleScyllaLeap(level, boss, state, attackTick);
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

        private static void spawnScyllaCrossLightning(LivingEntity boss) {
            double forwardAngle = Math.toRadians(getFloat(readField(boss, "yBodyRot"), boss.getYRot()))
                    + Math.PI / 2.0D;
            double forwardX = Math.cos(forwardAngle);
            double forwardZ = Math.sin(forwardAngle);
            double rightX = -forwardZ;
            double rightZ = forwardX;
            double minY = boss.getY() - 2.0D;
            double maxY = boss.getY() + 5.0D;

            for (int distance = 1; distance <= 6; distance++) {
                double d = distance;
                invoke(boss, "spawnLightning",
                        boss.getX() + forwardX * d, boss.getZ() + forwardZ * d,
                        minY, maxY, (float) forwardAngle, 0, 2.0F);
                invoke(boss, "spawnLightning",
                        boss.getX() - forwardX * d, boss.getZ() - forwardZ * d,
                        minY, maxY, (float) (forwardAngle + Math.PI), 0, 2.0F);
                invoke(boss, "spawnLightning",
                        boss.getX() + rightX * d, boss.getZ() + rightZ * d,
                        minY, maxY, (float) (forwardAngle + Math.PI / 2.0D), 0, 2.0F);
                invoke(boss, "spawnLightning",
                        boss.getX() - rightX * d, boss.getZ() - rightZ * d,
                        minY, maxY, (float) (forwardAngle - Math.PI / 2.0D), 0, 2.0F);
            }
        }

        private static void spawnRadialScyllaWaves(ServerLevel level, LivingEntity boss, int count) {
            try {
                Class<?> waveClass = Class.forName(SCYLLA_WAVE);
                Constructor<?> constructor = waveClass.getConstructor(
                        Level.class, LivingEntity.class, int.class, float.class);

                // Mirror Cataclysm's native SummonWave placement: all waves begin at
                // one shared point in front of Scylla. Only their headings are spread.
                // The previous perimeter placement caused the large 1.7 x 2.0 wave
                // hitboxes to overlap the boss and nearby terrain at spawn time.
                float bodyYaw = getFloat(readField(boss, "yBodyRot"), boss.getYRot());
                double facing = Math.toRadians(bodyYaw) + Math.PI / 2.0D;
                double spawnX = boss.getX() + Math.cos(facing) * 2.4D;
                double spawnY = boss.getY();
                double spawnZ = boss.getZ() + Math.sin(facing) * 2.4D;
                double angleStep = 360.0D / count;
                double firstAngleOffset = (count - 1) / 2.0D * angleStep;

                for (int i = 0; i < count; i++) {
                    // Same orientation math as Scylla_Entity.SummonWave, but 20
                    // evenly spaced headings cover the full 360-degree circle.
                    double angle = bodyYaw - firstAngleOffset + i * angleStep;
                    double rad = Math.toRadians(angle);
                    double dx = -Math.sin(rad);
                    double dz = Math.cos(rad);

                    Entity wave = (Entity) constructor.newInstance(level, boss, 80, 9.0F);
                    invoke(wave, "setPos", spawnX, spawnY, spawnZ);
                    invoke(wave, "setState", 1);
                    invoke(wave, "setYRot",
                            (float) -(Math.atan2(dx, dz) * (180.0D / Math.PI)));
                    wave.addTag("boss2_scylla_radial_wave");
                    level.addFreshEntity(wave);
                }
            } catch (Throwable throwable) {
                reportReflectionError("Scylla radial wave volley", throwable);
            }
        }

        private static void discardNativeScyllaWaves(ServerLevel level, LivingEntity boss) {
            List<Entity> waves = level.getEntitiesOfClass(Entity.class,
                    boss.getBoundingBox().inflate(48.0D),
                    entity -> entity.getClass().getName().equals(SCYLLA_WAVE)
                            && !entity.getTags().contains("boss2_scylla_radial_wave")
                            && boss.getUUID().equals(invoke(entity, "getOwner") instanceof Entity owner
                            ? owner.getUUID() : null));
            for (Entity wave : waves) {
                wave.discard();
            }
        }

        private static void discardCurrentScyllaAnchor(LivingEntity boss) {
            Entity anchor = (Entity) invoke(boss, "getAnchor");
            if (anchor != null && anchor.getClass().getName().equals(SCYLLA_ANCHOR)) {
                anchor.discard();
            }
        }

        private static Entity spawnScyllaHookToPlayer(ServerLevel level, LivingEntity boss, Player target) {
            try {
                Class<?> anchorClass = Class.forName(SCYLLA_ANCHOR);
                Constructor<?> constructor = anchorClass.getConstructor(Level.class, LivingEntity.class);
                Entity anchor = (Entity) constructor.newInstance(level, boss);

                double dx = target.getX() - boss.getX();
                // Match Cataclysm's native Scylla_Flying trajectory: aim from the
                // newly constructed anchor's launch Y, not from the boss's eye height.
                double dy = target.getY(0.3333333333333333D) - anchor.getY();
                double dz = target.getZ() - boss.getZ();
                double horizontal = Math.sqrt(dx * dx + dz * dz);

                invoke(anchor, "setBaseDamage",
                        configNumber("Scylla", "AnchorDamage",
                                boss.getAttributeValue(Attributes.ATTACK_DAMAGE)));
                invoke(anchor, "setPhase", getInt(invoke(boss, "isPhase"), 0));
                invoke(anchor, "setControllerUUID", boss.getUUID());
                invoke(anchor, "setHookMode", true);
                invoke(anchor, "shoot", dx, dy + horizontal * 0.20D, dz, 2.0F, 0.0F);
                invoke(boss, "setAnchorUUID", anchor.getUUID());
                level.addFreshEntity(anchor);
                return anchor;
            } catch (Throwable throwable) {
                reportReflectionError("Scylla leap hook", throwable);
            }
            return null;
        }

        private static void spawnRandomScyllaSpears(ServerLevel level, LivingEntity boss,
                                                     boolean lightning, int count) {
            // Spawn each spear outside Scylla's hitbox, on the same side as its travel
            // direction. This prevents the extra volley from starting inside the boss.
            double spawnRadius = boss.getBbWidth() * 0.5D + 0.65D;
            double spawnY = boss.getY() + Math.max(boss.getBbHeight() * 0.80D, 1.25D);

            for (int i = 0; i < count; i++) {
                double yaw = ThreadLocalRandom.current().nextDouble(0.0D, Math.PI * 2.0D);
                double pitch = ThreadLocalRandom.current().nextDouble(-0.24D, 0.28D);
                double horizontal = Math.cos(pitch);
                Vec3 direction = new Vec3(Math.cos(yaw) * horizontal,
                        Math.sin(pitch), Math.sin(yaw) * horizontal).normalize();
                double spawnX = boss.getX() + direction.x * spawnRadius;
                double spawnZ = boss.getZ() + direction.z * spawnRadius;
                spawnScyllaSpear(level, boss, lightning, direction, spawnX, spawnY, spawnZ);
            }
        }

        private static void spawnRadialWaterSpears(ServerLevel level, LivingEntity boss, int count) {
            // Keep the circular volley above the ground and outside Scylla's hitbox.
            double spawnRadius = boss.getBbWidth() * 0.5D + 0.65D;
            double spawnY = boss.getY() + Math.max(boss.getBbHeight() * 0.80D, 1.25D);
            for (int i = 0; i < count; i++) {
                double angle = Math.PI * 2.0D * i / count;
                Vec3 direction = new Vec3(Math.cos(angle), 0.04D, Math.sin(angle)).normalize();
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

        private static void handleScyllaLeap(ServerLevel level, LivingEntity entity,
                                              int state, int attackTick) {
            if (!(entity instanceof Mob boss)) {
                return;
            }

            UUID id = boss.getUUID();
            ScyllaLeap session = SCYLLA_LEAPS.get(id);

            // Capture the target exactly once at the beginning of the three-leap sequence.
            if (state == 15 && session == null) {
                LivingEntity selected = getTarget(boss);
                if (!(selected instanceof Player) || !selected.isAlive()) {
                    selected = nearbyPlayers(level, boss, 40.0D).stream().findFirst().orElse(null);
                }
                if (selected != null) {
                    session = new ScyllaLeap(selected.getUUID());
                    SCYLLA_LEAPS.put(id, session);
                }
            }

            if (session == null) {
                return;
            }

            Player selected = playerById(level, session.target);
            if (selected == null) {
                discardCurrentScyllaAnchor(boss);
                SCYLLA_LEAPS.remove(id);
                invoke(boss, "setFlying", false);
                invoke(boss, "setAttackState", 0);
                return;
            }

            if (state == 15 || state == 16 || state == 17) {
                setTarget(boss, selected);
            }

            // The first leap is performed by Cataclysm's original goal.
            // For leaps two and three, replay the same attack-state animation and timings
            // because the original goal applies a long cooldown after the first landing.
            if (state == 15 && session.manualCycle) {
                if (attackTick == 0) {
                    invoke(boss, "setEye", true);
                }
                if (attackTick < 47) {
                    invoke(boss, "lookAt", selected, 30.0F, 90.0F);
                    Object lookControl = invoke(boss, "getLookControl");
                    invoke(lookControl, "setLookAt", selected, 30.0F, 90.0F);
                }
                if (attackTick == 9) {
                    double dy = selected.getY() - boss.getY();
                    double up = 1.7D + Math.max(0.0D, Math.min(7.0D, dy * 0.075D));
                    invoke(boss, "setDeltaMovement", new Vec3(0.0D, up, 0.0D));
                }
                if (attackTick == 25) {
                    invoke(boss, "setFlying", true);
                    invoke(boss, "setDeltaMovement", Vec3.ZERO);
                }
                if (attackTick >= 47 && !session.anchorLaunched
                        && attackTick >= session.nextAnchorLaunchTick
                        && session.anchorAttempts < 3) {
                    // Reuse the native hook if the original goal already launched it.
                    Entity anchor = (Entity) invoke(boss, "getAnchor");
                    if (anchor == null) {
                        anchor = spawnScyllaHookToPlayer(level, boss, selected);
                    }
                    session.anchorLaunched = anchor != null;
                    if (session.anchorLaunched) {
                        session.anchorAttempts++;
                        session.lastAnchorLaunchTick = attackTick;
                    }
                }

                if (attackTick > 47) {
                    Entity anchor = (Entity) invoke(boss, "getAnchor");
                    boolean grabbed = anchor != null && Boolean.TRUE.equals(invoke(anchor, "getGrab"));
                    if (anchor != null && grabbed) {
                        // A hook that embedded in the ground far from the locked player
                        // is a miss, not a successful leap. Do not make Scylla dive to it.
                        if (anchor.distanceToSqr(selected) <= 16.0D) {
                            invoke(boss, "setFlying", false);
                            invoke(boss, "setEye", false);
                            session.hookSucceeded = true;
                            invoke(boss, "setAttackState", 16);
                        } else {
                            anchor.discard();
                            session.anchorLaunched = false;
                            session.nextAnchorLaunchTick = attackTick + 5;
                        }
                    } else if (anchor == null && session.anchorLaunched
                            && attackTick >= session.lastAnchorLaunchTick + 8) {
                        session.anchorLaunched = false;
                        session.nextAnchorLaunchTick = attackTick + 3;
                    }
                }
            }

            // Wait for Cataclysm's normal state-17 goal to finish and return to idle.
            if (state == 17 && attackTick >= 22) {
                session.sawFinalState = true;
            }

            if (state == 0 && session.sawFinalState) {
                session.completed++;
                if (session.completed < 3) {
                    session.sawFinalState = false;
                    session.manualCycle = true;
                    session.anchorLaunched = false;
                    session.anchorAttempts = 0;
                    session.nextAnchorLaunchTick = 47;
                    session.lastAnchorLaunchTick = 0;
                    session.hookSucceeded = false;
                    discardCurrentScyllaAnchor(boss);
                    invoke(boss, "setFlying", false);
                    invoke(boss, "setEye", true);
                    invoke(boss, "setAttackState", 15);
                } else {
                    invoke(boss, "setFlying", false);
                    invoke(boss, "setEye", false);
                    discardCurrentScyllaAnchor(boss);
                    SCYLLA_LEAPS.remove(id);
                }
            } else if (state != 15 && state != 16 && state != 17 && state != 0) {
                SCYLLA_LEAPS.remove(id);
            }
        }

        private static boolean isEnhanced(Entity entity, String expectedId) {
            if (entity == null || !entity.getTags().contains(ENHANCED_TAG)) {
                return false;
            }
            return expectedId.equals(String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())));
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

    private static final class BowVolley {
        private final UUID target;
        private final boolean airborne;
        private long nextAt;
        private int remaining;

        private BowVolley(UUID target, boolean airborne, long nextAt, int remaining) {
            this.target = target;
            this.airborne = airborne;
            this.nextAt = nextAt;
            this.remaining = remaining;
        }
    }

    private static final class ScyllaLeap {
        private final UUID target;
        private int completed;
        private boolean manualCycle;
        private boolean anchorLaunched;
        private boolean sawFinalState;
        private boolean hookSucceeded;
        private int anchorAttempts;
        private int nextAnchorLaunchTick = 47;
        private int lastAnchorLaunchTick;

        private ScyllaLeap(UUID target) {
            this.target = target;
        }
    }

    private static final class ScyllaWaveSequence {
        private final long secondVolleyAt;

        private ScyllaWaveSequence(long secondVolleyAt) {
            this.secondVolleyAt = secondVolleyAt;
        }
    }

    private static final class GrabSequence {
        private final Set<UUID> visited = new HashSet<>();
        private UUID currentTarget;
        private boolean succeeded;
        private boolean failed;
    }
}
