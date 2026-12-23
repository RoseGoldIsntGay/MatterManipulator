package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.recursive_pineapple.matter_manipulator.common.building.BlockSpec;
import com.recursive_pineapple.matter_manipulator.common.building.MultipartAnalysisResult;
import com.recursive_pineapple.matter_manipulator.common.building.PendingBlock;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.Location;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMConfig;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.Transform;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector3i;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

/**
 * Pastes a schematic over an earlier version of itself without undoing what players changed since.
 * <p>
 * A block that's still what an earlier version put there belongs to the schematic, so it's updated or removed. Anything
 * else was changed by hand and is left alone.
 */
public class SchematicUpdate {

    private final World world;
    private final boolean keepBlocksInEmptySpace;
    private final Layout target;
    private final List<Version> versions = new ArrayList<>();

    /** Blocks that were changed by hand, which the schematic would have replaced or removed. */
    public int kept;
    /** How many of those are where the schematic has a block of its own. */
    public int conflicts;

    private SchematicUpdate(MMConfig config, World world) {
        this.world = world;
        this.keepBlocksInEmptySpace = config.keepBlocksInEmptySpace;
        this.target = new Layout(config, config.schematic);

        for (SchematicRef ref : config.getPastedVersions()) {
            Schematic schematic = SchematicStore.get(world, ref.id);

            // Without it more blocks count as changed by hand, so nothing is lost
            SchematicWorld blocks = schematic == null ? null : new SchematicWorld(world, schematic, false);

            versions.add(new Version(new Layout(config, ref), blocks));
        }

        // the newest is the most likely to match
        Collections.reverse(versions);
    }

    /** @return null if this isn't an update */
    @Nullable
    public static SchematicUpdate create(MMState state, World world) {
        return state.config.getPastedVersions().isEmpty() ? null : new SchematicUpdate(state.config, world);
    }

    /** Where a version's blocks are in the world. */
    private static class Layout {

        final Location origin;
        final Transform transform;
        /** The part that's pasted, and the size of the whole schematic. */
        final Vector3i min, size, fullSize;
        final Vector3i minTile, maxTile;

        Layout(MMConfig config, SchematicRef ref) {
            Vector3i span = config.arraySpan == null ? new Vector3i() : config.arraySpan;

            origin = config.getSchematicOrigin();
            // the config's cached rotation gets cleared by the analysis
            transform = config.transform == null ? new Transform() : config.transform.copy();
            transform.cacheRotation();
            min = ref.getMin();
            size = ref.getCroppedSize();
            fullSize = ref.getSize();
            minTile = new Vector3i(span).min(new Vector3i());
            maxTile = new Vector3i(span).max(new Vector3i());
        }

        /** @return the position within the schematic, or null when it's outside the part that's pasted */
        @Nullable
        Vector3i toSchematic(int x, int y, int z) {
            Vector3i v = MMState.toSource(x - origin.x, y - origin.y, z - origin.z, transform).sub(min);

            if (!isWithin(v.x, size.x, minTile.x, maxTile.x)) return null;
            if (!isWithin(v.y, size.y, minTile.y, maxTile.y)) return null;
            if (!isWithin(v.z, size.z, minTile.z, maxTile.z)) return null;

            return v.set(Math.floorMod(v.x, size.x), Math.floorMod(v.y, size.y), Math.floorMod(v.z, size.z)).add(min);
        }

        /** Whether a position is in the part that's pasted, or was cropped away. */
        boolean isInWholeSchematic(int x, int y, int z) {
            Vector3i v = MMState.toSource(x - origin.x, y - origin.y, z - origin.z, transform);
            Vector3i start = new Vector3i(minTile).mul(size);
            Vector3i end = new Vector3i(maxTile).mul(size).add(fullSize);

            return v.x >= start.x && v.y >= start.y && v.z >= start.z && v.x < end.x && v.y < end.y && v.z < end.z;
        }

        private static boolean isWithin(int v, int size, int minTile, int maxTile) {
            int tile = Math.floorDiv(v, size);

            return tile >= minTile && tile <= maxTile;
        }

        /** @param v The position within the whole array */
        Vector3i toWorld(Vector3i v) {
            return transform.apply(new Vector3i(v).add(min)).add(origin.x, origin.y, origin.z);
        }
    }

    private class Version {

        final Layout layout;
        /** Null if it isn't available. */
        @Nullable
        final SchematicWorld blocks;

        Version(Layout layout, @Nullable SchematicWorld blocks) {
            this.layout = layout;
            this.blocks = blocks;
        }

        boolean matches(PendingBlock existing) {
            if (blocks == null) return false;

            Vector3i v = layout.toSchematic(existing.x, existing.y, existing.z);

            if (v == null) return false;

            PendingBlock block = blocks.analyze(v.x, v.y, v.z);

            if (block == null || block.spec.isAir()) return false;

            block.transform(layout.transform);

            return isSame(existing, block);
        }
    }

    /**
     * Checks if a pending block must be skipped because there's a block that was changed by hand.
     */
    public boolean keepsExisting(PendingBlock pending) {
        int x = pending.x, y = pending.y, z = pending.z;

        // nobody can have changed a part that wasn't pasted before
        if (wasCroppedAway(x, y, z)) return keepBlocksInEmptySpace && pending.spec.isAir();

        PendingBlock existing = getExisting(x, y, z);

        if (existing == null || isSame(existing, pending) || isFromEarlierVersion(existing)) return false;

        kept++;
        if (!pending.spec.isAir()) conflicts++;

        return true;
    }

    private boolean wasCroppedAway(int x, int y, int z) {
        boolean croppedAway = false;

        for (Version version : versions) {
            if (version.layout.toSchematic(x, y, z) != null) return false;

            croppedAway |= version.layout.isInWholeSchematic(x, y, z);
        }

        return croppedAway;
    }

    /** @return null when there's nothing worth keeping */
    @Nullable
    private PendingBlock getExisting(int x, int y, int z) {
        if (y < 0 || y > 255 || !world.getChunkProvider().chunkExists(x >> 4, z >> 4)) return null;

        Block block = world.getBlock(x, y, z);

        if (block.isAir(world, x, y, z)) return null;

        // grass, snow and the like appear by themselves
        if (block.isReplaceable(world, x, y, z) && !block.getMaterial().isLiquid()) return null;

        return PendingBlock.fromBlock(world, x, y, z).analyze(world.getTileEntity(x, y, z), PendingBlock.ANALYZE_ARCH | PendingBlock.ANALYZE_MP);
    }

    private boolean isFromEarlierVersion(PendingBlock existing) {
        for (Version version : versions) {
            if (version.matches(existing)) return true;
        }

        return false;
    }

    private static boolean isSame(PendingBlock existing, PendingBlock other) {
        if (isSoil(existing.getBlock()) && isSoil(other.getBlock())) return true;

        if (existing.mp != null || other.mp != null) {
            // the specs of multiparts are all the same
            return existing.mp instanceof MultipartAnalysisResult parts && parts.hasSameParts(other.mp);
        }

        return PendingBlock.areEquivalent(existing, other);
    }

    /** Dirt and grass turn into each other by themselves. */
    private static boolean isSoil(Block block) {
        return block == Blocks.dirt || block == Blocks.grass;
    }

    /**
     * Gets the blocks that have to be removed because the schematic became smaller, which are outside of what's pasted.
     * Goes over one position at a time, and returns null for the ones where nothing has to be done.
     */
    public Iterator<PendingBlock> getLeftovers() {
        List<Version> larger = new ArrayList<>();

        // what's outside of the crop isn't being pasted, so it has to stay
        boolean isCropped = !target.size.equals(target.fullSize);

        for (Version version : versions) {
            Vector3i end = new Vector3i(version.layout.min).add(version.layout.size);

            if (!isCropped && (end.x > target.size.x || end.y > target.size.y || end.z > target.size.z)) larger.add(version);
        }

        return new Leftovers(larger.iterator());
    }

    private class Leftovers implements Iterator<PendingBlock> {

        private final Iterator<Version> remaining;
        private final LongSet found = new LongOpenHashSet();

        private Version version;
        private Vector3i min, max;
        private int x, y, z;

        Leftovers(Iterator<Version> remaining) {
            this.remaining = remaining;
            nextVersion();
        }

        private void nextVersion() {
            version = remaining.hasNext() ? remaining.next() : null;

            if (version == null) return;

            Layout layout = version.layout;
            min = new Vector3i(layout.minTile).mul(layout.size);
            max = new Vector3i(layout.maxTile).add(1, 1, 1).mul(layout.size);
            x = min.x;
            y = min.y;
            z = min.z;
        }

        @Override
        public boolean hasNext() {
            return version != null;
        }

        @Override
        public PendingBlock next() {
            Version current = version;
            Vector3i v = current.layout.toWorld(new Vector3i(x, y, z));

            advance();

            if (target.toSchematic(v.x, v.y, v.z) != null) return null;

            PendingBlock existing = getExisting(v.x, v.y, v.z);

            if (existing == null || !current.matches(existing) || !found.add(CoordinatePacker.pack(v.x, v.y, v.z))) return null;

            return BlockSpec.AIR.instantiate(world, v.x, v.y, v.z);
        }

        private void advance() {
            if (++x < max.x) return;
            x = min.x;
            if (++z < max.z) return;
            z = min.z;
            if (++y < max.y) return;
            nextVersion();
        }
    }
}
