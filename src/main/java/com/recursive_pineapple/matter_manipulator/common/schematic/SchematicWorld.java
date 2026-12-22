package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;

import com.recursive_pineapple.matter_manipulator.MMMod;
import com.recursive_pineapple.matter_manipulator.common.building.BlockSpec;
import com.recursive_pineapple.matter_manipulator.common.building.InteropConstants;
import com.recursive_pineapple.matter_manipulator.common.building.MultipartAnalysisResult;
import com.recursive_pineapple.matter_manipulator.common.building.PendingBlock;
import com.recursive_pineapple.matter_manipulator.common.building.PendingMove;
import com.recursive_pineapple.matter_manipulator.common.building.ProxiedWorld;

import org.jetbrains.annotations.Nullable;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

/**
 * A read-only world containing only a schematic, with its lowest corner at 0, 0, 0. Copying from this gives the same
 * results as copying the same blocks from a real world.
 */
public class SchematicWorld extends ProxiedWorld {

    private final Schematic schematic;
    private final SchematicData data;
    private final boolean skipAir;

    private final Int2ObjectMap<TileEntity> tiles = new Int2ObjectOpenHashMap<>();
    private final Set<Block> failedBlocks = new HashSet<>();

    /** @param skipAir When true, air in the schematic is skipped instead of being pasted */
    public SchematicWorld(World world, Schematic schematic, boolean skipAir) {
        super(world, new SchematicWorldProvider(world.provider.dimensionId));

        this.isRemote = world.isRemote;
        this.schematic = schematic;
        this.data = schematic.data;
        this.skipAir = skipAir;
    }

    /** The world constructor binds its provider to itself, so the real world's provider can't be used. */
    private static class SchematicWorldProvider extends WorldProvider {

        SchematicWorldProvider(int dimensionId) {
            this.dimensionId = dimensionId;
        }

        @Override
        protected void registerWorldChunkManager() {}

        @Override
        public String getDimensionName() {
            return "Schematic";
        }
    }

    @Override
    public Block getBlock(int x, int y, int z) {
        Block block = data.contains(x, y, z) ? schematic.getBlock(data.index(x, y, z)) : null;

        return block == null ? Blocks.air : block;
    }

    @Override
    public int getBlockMetadata(int x, int y, int z) {
        return data.contains(x, y, z) ? data.getMeta(data.index(x, y, z)) : 0;
    }

    @Override
    public TileEntity getTileEntity(int x, int y, int z) {
        if (!data.contains(x, y, z)) return null;

        int index = data.index(x, y, z);
        NBTTagCompound shape = data.getShape(index);

        if (shape == null || schematic.getBlock(index) == null) return null;

        TileEntity tile = tiles.get(index);

        if (tile == null) {
            tile = TileEntity.createAndLoadEntity(shape);

            if (tile == null) return null;

            tile.setWorldObj(this);
            tile.xCoord = x;
            tile.yCoord = y;
            tile.zCoord = z;

            tiles.put(index, tile);
        }

        return tile;
    }

    @Override
    public boolean blockExists(int x, int y, int z) {
        return data.contains(x, y, z);
    }

    /**
     * Analyzes a block, like copying does for blocks in a real world.
     *
     * @return null if the block has to be skipped
     */
    @Nullable
    public PendingBlock analyze(int x, int y, int z) {
        Block block = schematic.getBlock(data.index(x, y, z));

        if (block == null) return null;
        if (block == Blocks.air) return skipAir ? null : BlockSpec.AIR.instantiate(this, x, y, z);

        try {
            return data.getParts(data.index(x, y, z)) != null ? analyzeMultipart(block, x, y, z) : analyzeBlock(block, x, y, z);
        } catch (Exception e) {
            // modded blocks may expect their tile entity or a real world
            if (failedBlocks.add(block)) {
                MMMod.LOG.warn("Could not load block {} from a schematic, it will be skipped", data.getBlockName(data.index(x, y, z)), e);
            }

            return null;
        }
    }

    private PendingBlock analyzeBlock(Block block, int x, int y, int z) {
        BlockSpec spec = BlockSpec.fromBlock(null, this, x, y, z);

        if (spec.skipWhenCopying()) return null;

        // Blocks without an item can't be paid for, and the free ones only make sense with their tile entity
        if (spec.isFree() || spec.toStack(1) == null) return null;

        PendingBlock pending = spec.instantiate(this, x, y, z);

        if (PendingMove.isAttached(this, x, y, z)) pending.buildOrder = Math.max(pending.buildOrder, 100);

        return pending;
    }

    private PendingBlock analyzeMultipart(Block block, int x, int y, int z) {
        // The block counts as free since its parts are what costs items, so there must be at least one
        MultipartAnalysisResult parts = MultipartAnalysisResult.fromMicroblocks(data.getParts(data.index(x, y, z)));

        if (parts == null || !InteropConstants.FMP_BLOCK.matches(block, 0)) return null;

        PendingBlock pending = new BlockSpec().setObject(block, 0).instantiate(this, x, y, z);

        pending.mp = parts;

        return pending;
    }
}
