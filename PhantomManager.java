package com.phantomvisuals;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Slime;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

/**
 * Client-only "phantom" logic. Nothing here is sent to the server and the mobs exist only on your screen.
 * Cobblestone = spawner, oak planks = damager, oak log = chunk loader.
 */
public final class PhantomManager {
    private PhantomManager() {}

    private static final RandomSource RNG = RandomSource.create();

    private static final Map<BlockPos, Integer> spawners = new HashMap<>(); // pos -> countdown
    private static final Set<BlockPos> damagers = new HashSet<>();
    private static final Set<BlockPos> loaders = new HashSet<>();
    private static final Map<BlockPos, Integer> damagerTimers = new HashMap<>();
    private static final List<Fake> fakes = new ArrayList<>();
    private static int tickCount = 0;
    private static int nextId = 1_500_000_000;

    private static final class Fake {
        LivingEntity entity;
        BlockPos owner;
        double x, y, z, baseY;
        double vx, vz;
        float yaw;
        float hp;
        int turnTimer;
        int hopTimer;
        boolean dying;
        int dyingTicks;
        boolean magma;
    }

    public static void clear() {
        spawners.clear(); damagers.clear(); loaders.clear(); damagerTimers.clear();
        fakes.clear();
    }

    public static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        Player player = mc.player;
        if (level == null || player == null) {
            if (!fakes.isEmpty() || !spawners.isEmpty()) clear();
            return;
        }
        if (mc.isPaused()) return;
        tickCount++;

        if (tickCount % 10 == 1) scan(level, player.blockPosition());

        tickSpawners(level);
        tickDamagers(level);
        tickFakes(level);
        if (tickCount % 10 == 0) tickLoaders(level, player);
    }

    // ---------------------------------------------------------------- scanning
    private static void scan(ClientLevel level, BlockPos center) {
        int r = Config.INSTANCE.scanRadius;
        Set<BlockPos> foundS = new HashSet<>(), foundD = new HashSet<>(), foundL = new HashSet<>();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = -r; x <= r; x++)
            for (int y = -r; y <= r; y++)
                for (int z = -r; z <= r; z++) {
                    m.set(center.getX() + x, center.getY() + y, center.getZ() + z);
                    BlockState s = level.getBlockState(m);
                    if (s.isAir()) continue;
                    if (s.is(Blocks.COBBLESTONE)) foundS.add(m.immutable());
                    else if (s.is(Blocks.OAK_PLANKS)) foundD.add(m.immutable());
                    else if (s.is(Blocks.OAK_LOG)) foundL.add(m.immutable());
                }
        // keep entries that are still far away (outside the scan box) so they do not reset
        reconcile(spawners.keySet(), foundS, center, r);
        reconcile(damagers, foundD, center, r);
        reconcile(loaders, foundL, center, r);
        for (BlockPos p : foundS) spawners.putIfAbsent(p, 20);
        damagers.addAll(foundD);
        loaders.addAll(foundL);
        damagerTimers.keySet().retainAll(damagers);

        // remove mobs whose spawner no longer exists
        Iterator<Fake> it = fakes.iterator();
        while (it.hasNext()) {
            Fake f = it.next();
            if (!spawners.containsKey(f.owner)) {
                level.removeEntity(f.entity.getId(), Entity.RemovalReason.DISCARDED);
                it.remove();
            }
        }
    }

    private static void reconcile(Set<BlockPos> known, Set<BlockPos> found, BlockPos c, int r) {
        known.removeIf(p -> Math.abs(p.getX() - c.getX()) <= r && Math.abs(p.getY() - c.getY()) <= r
                && Math.abs(p.getZ() - c.getZ()) <= r && !found.contains(p));
    }

    // ---------------------------------------------------------------- spawners
    private static void tickSpawners(ClientLevel level) {
        Config cfg = Config.INSTANCE;
        for (Map.Entry<BlockPos, Integer> e : spawners.entrySet()) {
            BlockPos pos = e.getKey();
            // vanilla-like flame particles around the cage
            if (tickCount % 4 == 0) {
                level.addParticle(ParticleTypes.SMOKE, pos.getX() + RNG.nextDouble(), pos.getY() + RNG.nextDouble(),
                        pos.getZ() + RNG.nextDouble(), 0, 0, 0);
                level.addParticle(ParticleTypes.FLAME, pos.getX() + RNG.nextDouble(), pos.getY() + RNG.nextDouble(),
                        pos.getZ() + RNG.nextDouble(), 0, 0, 0);
            }
            int t = e.getValue() - 1;
            if (t > 0) { e.setValue(t); continue; }
            e.setValue(cfg.spawnIntervalTicks);

            int count = 0;
            for (Fake f : fakes) if (f.owner.equals(pos) && !f.dying) count++;
            if (count >= cfg.maxMobsPerSpawner) continue;
            trySpawn(level, pos);
        }
    }

    private static void trySpawn(ClientLevel level, BlockPos spawner) {
        Config cfg = Config.INSTANCE;
        for (int i = 0; i < 12; i++) {
            int dx = RNG.nextInt(cfg.spawnRadius * 2 + 1) - cfg.spawnRadius;
            int dz = RNG.nextInt(cfg.spawnRadius * 2 + 1) - cfg.spawnRadius;
            int dy = RNG.nextInt(3) - 1;
            // start next to the spawner and look DOWN for the first floor (spawner may hang above the platform)
            for (int down = 0; down <= (cfg.requireGround ? cfg.spawnDepth : 0); down++) {
                BlockPos feet = spawner.offset(dx, dy - down, dz);
                if (freeSpace(level, feet)) {
                    spawnFake(level, spawner, feet);
                    return;
                }
            }
        }
    }

    private static boolean freeSpace(ClientLevel level, BlockPos feet) {
        return level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()
                && (!Config.INSTANCE.requireGround || !level.getBlockState(feet.below()).isAir())
                && level.getFluidState(feet).isEmpty();
    }

    private static void spawnFake(ClientLevel level, BlockPos spawner, BlockPos feet) {
        boolean magma = Config.INSTANCE.mob.equalsIgnoreCase("magma_cube");
        EntityType<?> type = magma ? EntityType.MAGMA_CUBE : EntityType.CREEPER;
        Entity ent = type.create(level, EntitySpawnReason.LOAD);
        if (!(ent instanceof LivingEntity living)) return;
        if (ent instanceof Slime slime) slime.setSize(1, true);

        Fake f = new Fake();
        f.entity = living;
        f.owner = spawner;
        f.magma = magma;
        f.x = feet.getX() + 0.5; f.y = feet.getY(); f.z = feet.getZ() + 0.5; f.baseY = f.y;
        f.hp = magma ? 4f : 20f;
        f.yaw = RNG.nextFloat() * 360f;
        applyPose(f);
        ent.setId(nextId++);
        level.addEntity(ent);
        fakes.add(f);

        for (int i = 0; i < 12; i++) {
            level.addParticle(ParticleTypes.FLAME, f.x + (RNG.nextDouble() - .5), f.y + RNG.nextDouble(),
                    f.z + (RNG.nextDouble() - .5), 0, 0.02, 0);
            level.addParticle(ParticleTypes.SMOKE, f.x + (RNG.nextDouble() - .5), f.y + RNG.nextDouble(),
                    f.z + (RNG.nextDouble() - .5), 0, 0.02, 0);
        }
    }

    private static void applyPose(Fake f) {
        LivingEntity e = f.entity;
        e.setOldPosAndRot();
        e.setPos(f.x, f.y, f.z);
        e.setYRot(f.yaw);
        e.yBodyRot = f.yaw; e.yBodyRotO = f.yaw;
        e.yHeadRot = f.yaw; e.yHeadRotO = f.yaw;
    }

    // ---------------------------------------------------------------- mobs
    private static void tickFakes(ClientLevel level) {
        Iterator<Fake> it = fakes.iterator();
        while (it.hasNext()) {
            Fake f = it.next();
            if (f.dying) {
                f.dyingTicks++;
                if (f.dyingTicks >= 20) {
                    for (int i = 0; i < 20; i++) {
                        level.addParticle(ParticleTypes.POOF, f.x + (RNG.nextDouble() - .5) * 0.8,
                                f.y + RNG.nextDouble(), f.z + (RNG.nextDouble() - .5) * 0.8, 0, 0.02, 0);
                    }
                    level.removeEntity(f.entity.getId(), Entity.RemovalReason.DISCARDED);
                    it.remove();
                }
                continue;
            }
            // wandering
            if (--f.turnTimer <= 0) {
                f.turnTimer = 20 + RNG.nextInt(40);
                if (RNG.nextInt(4) == 0) { f.vx = 0; f.vz = 0; }
                else {
                    double a = RNG.nextDouble() * Math.PI * 2;
                    double speed = f.magma ? 0.06 : 0.04;
                    f.vx = Math.cos(a) * speed; f.vz = Math.sin(a) * speed;
                    f.yaw = (float) Math.toDegrees(Math.atan2(-f.vx, f.vz));
                }
            }
            double nx = f.x + f.vx, nz = f.z + f.vz;
            BlockPos next = BlockPos.containing(nx, f.baseY, nz);
            boolean inRange = Math.abs(nx - (f.owner.getX() + .5)) <= Config.INSTANCE.spawnRadius + 2
                    && Math.abs(nz - (f.owner.getZ() + .5)) <= Config.INSTANCE.spawnRadius + 2;
            if ((f.vx != 0 || f.vz != 0) && inRange && freeSpace(level, next)) { f.x = nx; f.z = nz; }
            else { f.vx = 0; f.vz = 0; }

            // optional gravity: fall until something solid is below (off by default = mobs stay at spawner height)
            if (Config.INSTANCE.gravity) {
                BlockPos below = BlockPos.containing(f.x, f.baseY - 0.1, f.z);
                if (level.getBlockState(below).getCollisionShape(level, below).isEmpty()) f.baseY -= 0.25;
                f.y = f.baseY;
            }
            // magma cube hops
            if (f.magma) {
                f.hopTimer++;
                double hop = Math.max(0, Math.sin(f.hopTimer * 0.25)) * 0.35;
                f.y = f.baseY + hop;
                f.entity.setOnGround(hop < 0.02);
            }
            applyPose(f);
        }
    }

    // ---------------------------------------------------------------- damager
    private static void tickDamagers(ClientLevel level) {
        Config cfg = Config.INSTANCE;
        for (BlockPos d : damagers) {
            int t = damagerTimers.getOrDefault(d, cfg.damagerIntervalTicks) - 1;
            if (t > 0) { damagerTimers.put(d, t); continue; }
            damagerTimers.put(d, cfg.damagerIntervalTicks);

            double cx = d.getX() + .5, cy = d.getY() + .5, cz = d.getZ() + .5;
            boolean hitAny = false;
            for (Fake f : fakes) {
                if (f.dying) continue;
                double dx = f.x - cx, dz = f.z - cz;
                if (dx * dx + dz * dz > cfg.damagerRadius * cfg.damagerRadius || Math.abs(f.y - cy) > 3) continue;
                hitAny = true;
                f.hp -= cfg.damagerDamage;
                level.addParticle(ParticleTypes.SWEEP_ATTACK, f.x, f.y + 0.7, f.z, 0, 0, 0);
                for (int i = 0; i < 4; i++)
                    level.addParticle(ParticleTypes.CRIT, f.x + (RNG.nextDouble() - .5) * .6, f.y + RNG.nextDouble(),
                            f.z + (RNG.nextDouble() - .5) * .6, (RNG.nextDouble() - .5) * .3, .2, (RNG.nextDouble() - .5) * .3);
                if (f.hp <= 0) {
                    f.dying = true; f.dyingTicks = 0;
                    f.entity.setHealth(0f);          // plays vanilla death animation (falls over)
                    level.playLocalSound(f.x, f.y, f.z, f.magma ? SoundEvents.MAGMA_CUBE_DEATH : SoundEvents.CREEPER_DEATH,
                            SoundSource.HOSTILE, 1f, 1f, false);
                } else {
                    f.entity.handleEntityEvent((byte) 2); // hurt flash + hurt sound
                }
            }
            if (hitAny) {
                // sword sweep sound (not the critical one) + sweep particle at the damager
                level.playLocalSound(cx, cy, cz, SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.BLOCKS, 1f, 1f, false);
                level.addParticle(ParticleTypes.SWEEP_ATTACK, cx, cy + 0.6, cz, 0, 0, 0);
            }
        }
    }

    // ---------------------------------------------------------------- chunk loader borders
    private static void tickLoaders(ClientLevel level, Player player) {
        int n = Config.INSTANCE.loaderChunks;
        if (n != 1 && n != 3 && n != 5) n = 3;
        int half = (n - 1) / 2;
        DustParticleOptions yellow = new DustParticleOptions(0xFFD21F, 1.2f);
        int shown = 0;
        for (BlockPos p : loaders) {
            if (shown++ >= 4) break;
            int cx = p.getX() >> 4, cz = p.getZ() >> 4;
            int minX = (cx - half) * 16, maxX = (cx + half + 1) * 16;
            int minZ = (cz - half) * 16, maxZ = (cz + half + 1) * 16;
            double y = p.getY() + 1.1;
            for (int i = 0; i <= maxX - minX; i += 2) {
                level.addParticle(yellow, minX + i, y, minZ, 0, 0, 0);
                level.addParticle(yellow, minX + i, y, maxZ, 0, 0, 0);
            }
            for (int i = 0; i <= maxZ - minZ; i += 2) {
                level.addParticle(yellow, minX, y, minZ + i, 0, 0, 0);
                level.addParticle(yellow, maxX, y, minZ + i, 0, 0, 0);
            }
            for (int h = 0; h <= 10; h++) {
                double yy = p.getY() + h;
                level.addParticle(yellow, minX, yy, minZ, 0, 0, 0);
                level.addParticle(yellow, maxX, yy, minZ, 0, 0, 0);
                level.addParticle(yellow, minX, yy, maxZ, 0, 0, 0);
                level.addParticle(yellow, maxX, yy, maxZ, 0, 0, 0);
            }
        }
    }
}
