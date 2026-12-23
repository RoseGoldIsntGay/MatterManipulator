package com.recursive_pineapple.matter_manipulator.common.items.manipulator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import javax.annotation.Nullable;

import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import com.recursive_pineapple.matter_manipulator.common.building.BlockSpec;
import com.recursive_pineapple.matter_manipulator.common.data.WeightedSpecList;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.BlockRemoveMode;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.BlockSelectMode;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.InterfaceCopyMode;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.P2PInterfaceCopyMode;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.PendingAction;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.PlaceMode;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.MMState.Shape;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicPlacement;
import com.recursive_pineapple.matter_manipulator.common.schematic.SchematicRef;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3i;

public class MMConfig {

    private static final int MAX_PLACEMENTS = 8;

    public PendingAction action;
    public BlockSelectMode blockSelectMode = BlockSelectMode.ALL;
    public BlockRemoveMode removeMode = BlockRemoveMode.ALL;
    public PlaceMode placeMode = PlaceMode.GEOMETRY;
    public Shape shape = Shape.LINE;

    public Location coordA, coordB, coordC;
    /** What's pasted in schematic mode, and which part of it. */
    @Nullable
    public SchematicRef schematic;
    /** The first corner of the crop that's being marked, in the schematic's own coordinates. */
    @Nullable
    public Vector3i cropStart;
    /** When true, blocks in the world are left alone where the schematic is empty, instead of being removed. */
    public boolean keepBlocksInEmptySpace = false;
    /** When true, pasting over an earlier version of a schematic leaves blocks that were changed by hand alone. */
    public boolean keepManualChanges = true;
    /** Where schematics were pasted, least recent first. */
    public List<SchematicPlacement> placements = new ArrayList<>();
    // these are used to determine which blocks are being moved
    // if any are non-null, then the corresponding block is being moved
    public Vector3i coordAOffset, coordBOffset, coordCOffset;

    public WeightedSpecList corners = new WeightedSpecList(BlockSpec.air());
    public WeightedSpecList edges = new WeightedSpecList(BlockSpec.air());
    public WeightedSpecList faces = new WeightedSpecList(BlockSpec.air());
    public WeightedSpecList volumes = new WeightedSpecList(BlockSpec.air());
    public BlockSpec cables = BlockSpec.air();
    /** The bends between coord A and coord B in cables mode, in placement order. Null when there are none. */
    public List<Vector3i> cableCorners;
    // The GT colour (-1 = unpainted)
    public byte cableColour = -1;

    public Vector3i cableHatchA, cableHatchB;

    /** These blocks are what gets removed when exchanging */
    public WeightedSpecList replaceWhitelist = new WeightedSpecList(BlockSpec.air());
    /** These blocks are what gets placed when exchanging */
    public WeightedSpecList replaceWith = new WeightedSpecList(BlockSpec.air());

    @Nullable
    public Transform transform;
    /** The array size in repetitions */
    public Vector3i arraySpan;

    public boolean linkExternalHubs = false;

    /**
     * When true, CRIBs (Crafting Input Buses) in the copy region are replaced with Crafting Input Proxies linked to the
     * source CRIB.
     */
    public boolean replaceCribsWithProxies = false;
    public InterfaceCopyMode interfaceCopyMode = InterfaceCopyMode.COPY;
    public P2PInterfaceCopyMode p2pInterfaceCopyMode = P2PInterfaceCopyMode.COPY_PATTERNS;
    /**
     * When true, AE patterns from the copied interfaces will be applied to the pasted interfaces
     */
    public boolean shouldCopyAEPatterns = false;

    /** Whether a schematic is loaded and being used. */
    public boolean usesSchematic() {
        return schematic != null && placeMode == PlaceMode.SCHEMATIC;
    }

    /** Whether something is being pasted, which is either a region or a schematic. */
    public boolean isCopying() {
        return placeMode == PlaceMode.COPYING || placeMode == PlaceMode.SCHEMATIC;
    }

    // #region Cropping

    /**
     * Gets where the schematic's first block goes, even when it's cropped away.
     * Coord C is where the first block that's left goes.
     */
    @Nullable
    public Location getSchematicOrigin() {
        if (schematic == null || coordC == null) return null;

        Vector3i offset = rotate(schematic.getMin());

        return coordC.clone().offset(-offset.x, -offset.y, -offset.z);
    }

    private void setSchematic(SchematicRef schematic, @Nullable Location origin) {
        this.schematic = schematic;

        if (origin == null) return;

        Vector3i offset = rotate(schematic.getMin());

        coordC = origin.clone().offset(offset.x, offset.y, offset.z);
    }

    /** Changes the schematic or its crop, without moving it in the world. */
    public void replaceSchematic(SchematicRef schematic) {
        setSchematic(schematic, getSchematicOrigin());
    }

    private Vector3i rotate(Vector3i v) {
        return transform == null ? v : transform.apply(v);
    }

    private Vector3i unrotate(Vector3i v) {
        return transform == null ? v : transform.applyInverse(v);
    }

    /** Converts a position in the world to the closest one in the schematic. Requires a paste location. */
    public Vector3i toSchematic(Vector3i v) {
        Location origin = getSchematicOrigin();

        return unrotate(new Vector3i(v).sub(origin.toVec()))
            .max(new Vector3i())
            .min(schematic.getSize().sub(1, 1, 1));
    }

    /** Gets the box in the world between two positions in the schematic. Requires a paste location. */
    public VoxelAABB getSchematicBox(Vector3i a, Vector3i b) {
        Vector3i origin = getSchematicOrigin().toVec();

        return new VoxelAABB(rotate(new Vector3i(a)).add(origin), rotate(new Vector3i(b)).add(origin));
    }

    /** The offset from the schematic's first block to its lowest corner in the world. */
    private Vector3i getLowestCorner() {
        return rotate(schematic.getSize().sub(1, 1, 1)).min(new Vector3i());
    }

    /**
     * Gets a corner of the crop, relative to the whole schematic's lowest corner in the world.
     *
     * @param high Whether to get the corner with the highest coordinates, or the one with the lowest
     */
    public Vector3i getCropCorner(boolean high) {
        Vector3i a = rotate(schematic.getMin()), b = rotate(schematic.getMax());

        return (high ? a.max(b) : a.min(b)).sub(getLowestCorner());
    }

    /** Moves a corner of the crop, up to the opposite one. See {@link #getCropCorner(boolean)}. */
    public void setCropCorner(boolean high, Vector3i corner) {
        Vector3i other = getCropCorner(!high);
        Vector3i moved = high ? new Vector3i(corner).max(other) : new Vector3i(corner).min(other);

        setCropCorners(moved, other);
    }

    private void setCropCorners(Vector3i a, Vector3i b) {
        Vector3i lowest = getLowestCorner();
        Vector3i last = rotate(schematic.getSize().sub(1, 1, 1)).absolute();

        Vector3i a2 = new Vector3i(a).max(new Vector3i()).min(last).add(lowest);
        Vector3i b2 = new Vector3i(b).max(new Vector3i()).min(last).add(lowest);

        replaceSchematic(
            schematic.withCrop(unrotate(a2), unrotate(b2))
        );
    }

    /**
     * Moves the crop up or down by its height. If nothing is cropped vertically, it becomes the first layer.
     *
     * @return false when there are no more layers in that direction
     */
    public boolean moveCropLayer(boolean up) {
        Vector3i low = getCropCorner(false), high = getCropCorner(true);
        int last = Math.abs(rotate(schematic.getSize().sub(1, 1, 1)).y);

        if (low.y == 0 && high.y == last) {
            low.y = high.y = up ? 0 : last;
        } else {
            int height = high.y - low.y + 1;

            if (up ? high.y == last : low.y == 0) return false;

            // the last step can be smaller, but the crop stays as high as it was
            low.y = Math.max(0, Math.min(last - height + 1, low.y + (up ? height : -height)));
            high.y = low.y + height - 1;
        }

        setCropCorners(low, high);

        return true;
    }

    // #endregion

    /** Gets the record of what was pasted at the current paste location, with the same rotation and stacking. */
    @Nullable
    public SchematicPlacement getPlacement() {
        Location origin = getSchematicOrigin();

        if (origin == null) return null;

        for (SchematicPlacement placement : placements) {
            if (placement.isAt(origin, transform, arraySpan)) return placement;
        }

        return null;
    }

    /** Goes back to something that was pasted earlier. */
    public void restorePlacement(SchematicPlacement placement) {
        transform = placement.transform == null ? null : placement.transform.copy();
        arraySpan = placement.arraySpan == null ? null : new Vector3i(placement.arraySpan);
        setSchematic(placement.latest, placement.location);
    }

    /** Gets the earlier versions of the schematic that manual changes are detected with, empty if this isn't an update. */
    public List<SchematicRef> getPastedVersions() {
        SchematicPlacement placement = usesSchematic() && keepManualChanges ? getPlacement() : null;

        return placement == null ? Collections.emptyList() : placement.getVersionsBefore(schematic);
    }

    /** Called when the schematic starts being pasted. */
    public void startPlacement() {
        SchematicPlacement placement = getPlacement();

        if (placement == null) placement = new SchematicPlacement(getSchematicOrigin(), transform, arraySpan);

        placement.start(schematic);

        placements.remove(placement);
        placements.add(placement);

        while (placements.size() > MAX_PLACEMENTS)
            placements.remove(0);
    }

    /**
     * Gets the first corner of what's being copied or moved.
     * Schematics have their own coordinate space, but count as being in the same world as the paste location.
     */
    public Location getSourceA() {
        return placeMode == PlaceMode.SCHEMATIC ? getSchematicCorner(false) : coordA;
    }

    /** Gets the second corner of what's being copied or moved. See {@link #getSourceA()}. */
    public Location getSourceB() {
        return placeMode == PlaceMode.SCHEMATIC ? getSchematicCorner(true) : coordB;
    }

    private Location getSchematicCorner(boolean max) {
        if (schematic == null || coordC == null) return null;

        Vector3i corner = max ? schematic.getMax() : schematic.getMin();

        return new Location(coordC.worldId, corner.x, corner.y, corner.z);
    }

    public Location getCoordA(World world, Vector3i lookingAt) {
        if (coordAOffset == null) {
            return coordA;
        } else {
            return new Location(world, new Vector3i(lookingAt).add(coordAOffset));
        }
    }

    public Location getCoordB(World world, Vector3i lookingAt) {
        if (coordBOffset == null) {
            return coordB;
        } else {
            return new Location(world, new Vector3i(lookingAt).add(coordBOffset));
        }
    }

    public Location getCoordC(World world, Vector3i lookingAt) {
        if (coordCOffset == null) {
            return coordC;
        } else {
            return new Location(world, new Vector3i(lookingAt).add(coordCOffset));
        }
    }

    public static class VoxelAABB {

        public Vector3i origin, a, b;

        public VoxelAABB() {
            origin = new Vector3i();
            a = new Vector3i();
            b = new Vector3i();
        }

        public VoxelAABB(Vector3i a, Vector3i b) {
            this.origin = new Vector3i(a);
            this.a = new Vector3i(a);
            this.b = new Vector3i(b);
        }

        public Vector3i min() {
            return new Vector3i(a).min(b);
        }

        public Vector3i max() {
            return new Vector3i(a).max(b);
        }

        public VoxelAABB union(Vector3i v) {
            Vector3i min = min(), max = max();

            a.set(v)
                .min(min);
            b.set(v)
                .max(max);

            return this;
        }

        public VoxelAABB union(VoxelAABB other) {
            Vector3i min = min(), max = max();

            a.set(min)
                .min(other.min());
            b.set(max)
                .max(other.max());

            return this;
        }

        public VoxelAABB moveOrigin(Vector3i newOrigin) {
            b.sub(origin).add(newOrigin);
            a.sub(origin).add(newOrigin);
            origin.set(newOrigin);

            return this;
        }

        public VoxelAABB scale(int x, int y, int z) {
            int dirX = b.x < a.x ? -1 : 1;
            int dirY = b.y < a.y ? -1 : 1;
            int dirZ = b.z < a.z ? -1 : 1;

            Vector3i size = size();

            size.mul(x, y, z);
            size.mul(dirX, dirY, dirZ);
            size.add(origin);

            VoxelAABB other = clone();

            other.moveOrigin(size);

            union(other);

            return this;
        }

        public VoxelAABB clone() {
            VoxelAABB dup = new VoxelAABB();
            dup.origin = new Vector3i(origin);
            dup.a = new Vector3i(a);
            dup.b = new Vector3i(b);
            return dup;
        }

        public Vector3i span() {
            Vector3i min = min(), max = max();

            return new Vector3i(max.x - min.x, max.y - min.y, max.z - min.z);
        }

        public Vector3i size() {
            Vector3i min = min(), max = max();

            return new Vector3i(max.x - min.x + 1, max.y - min.y + 1, max.z - min.z + 1);
        }

        public AxisAlignedBB toBoundingBox() {
            Vector3i min = min(), max = max();

            return AxisAlignedBB.getBoundingBox(min.x, min.y, min.z, max.x + 1, max.y + 1, max.z + 1);
        }

        public String describe() {
            Vector3i size = size();

            return String.format(
                "dX=%,d dY=%,d dZ=%,d V=%,d",
                Math.abs(size.x),
                Math.abs(size.y),
                Math.abs(size.z),
                size.x * size.y * size.z
            );
        }
    }

    public Vector3i getArrayMult(
        World world,
        Location sourceA,
        Location sourceB,
        Location dest,
        Vector3i lookingAt
    ) {
        if (!Location.areCompatible(sourceA, sourceB, dest)) return new Vector3i(1);

        Vector3i array = new Vector3i(lookingAt).sub(dest.toVec());

        Vector3i delta = sourceB.toVec()
            .sub(sourceA.toVec());

        if (transform != null) {
            Vector3f v2 = new Vector3f(array).mulTransposeDirection(new Matrix4f(transform.getRotation()).invert());

            array.x = Math.round(v2.x);
            array.y = Math.round(v2.y);
            array.z = Math.round(v2.z);
        }

        array.x = delta.x == 0 ? array.x : Math.floorDiv(array.x, delta.x + (delta.x < 0 ? -1 : 1));
        array.y = delta.y == 0 ? array.y : Math.floorDiv(array.y, delta.y + (delta.y < 0 ? -1 : 1));
        array.z = delta.z == 0 ? array.z : Math.floorDiv(array.z, delta.z + (delta.z < 0 ? -1 : 1));

        return array;
    }

    public VoxelAABB getPasteVisualDeltas(World world, boolean transform) {
        Location coordA = getSourceA();
        Location coordB = getSourceB();

        if (!Location.areCompatible(coordA, coordB, coordC)) return null;
        if (world != null && coordA.worldId != world.provider.dimensionId) return null;

        VoxelAABB aabb = new VoxelAABB(coordA.toVec(), coordB.toVec());

        aabb.moveOrigin(coordC.toVec());

        if (arraySpan != null) {
            aabb.scale(arraySpan.x, arraySpan.y, arraySpan.z);
        }

        if (transform && this.transform != null) {
            this.transform.apply(aabb);
        }

        return aabb;
    }

    public VoxelAABB getCopyVisualDeltas(World world) {
        if (!Location.areCompatible(coordA, coordB)) return null;
        if (world != null && coordA.worldId != world.provider.dimensionId) return null;

        return new VoxelAABB(coordA.toVec(), coordB.toVec());
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + ((action == null) ? 0 : action.hashCode());
        result = prime * result + ((blockSelectMode == null) ? 0 : blockSelectMode.hashCode());
        result = prime * result + ((removeMode == null) ? 0 : removeMode.hashCode());
        result = prime * result + ((placeMode == null) ? 0 : placeMode.hashCode());
        result = prime * result + ((shape == null) ? 0 : shape.hashCode());
        result = prime * result + ((coordA == null) ? 0 : coordA.hashCode());
        result = prime * result + ((coordB == null) ? 0 : coordB.hashCode());
        result = prime * result + ((coordC == null) ? 0 : coordC.hashCode());
        result = prime * result + ((schematic == null) ? 0 : schematic.hashCode());
        result = prime * result + Boolean.hashCode(keepBlocksInEmptySpace);
        result = prime * result + Boolean.hashCode(keepManualChanges);
        result = prime * result + placements.hashCode();
        result = prime * result + Objects.hashCode(cropStart);
        result = prime * result + ((coordAOffset == null) ? 0 : coordAOffset.hashCode());
        result = prime * result + ((coordBOffset == null) ? 0 : coordBOffset.hashCode());
        result = prime * result + ((coordCOffset == null) ? 0 : coordCOffset.hashCode());
        result = prime * result + ((corners == null) ? 0 : corners.hashCode());
        result = prime * result + ((edges == null) ? 0 : edges.hashCode());
        result = prime * result + ((faces == null) ? 0 : faces.hashCode());
        result = prime * result + ((volumes == null) ? 0 : volumes.hashCode());
        result = prime * result + ((cables == null) ? 0 : cables.hashCode());
        result = prime * result + ((cableCorners == null) ? 0 : cableCorners.hashCode());
        result = prime * result + Byte.hashCode(cableColour);
        result = prime * result + ((cableHatchA == null) ? 0 : cableHatchA.hashCode());
        result = prime * result + ((cableHatchB == null) ? 0 : cableHatchB.hashCode());
        result = prime * result + ((replaceWhitelist == null) ? 0 : replaceWhitelist.hashCode());
        result = prime * result + ((replaceWith == null) ? 0 : replaceWith.hashCode());
        result = prime * result + ((transform == null) ? 0 : transform.hashCode());
        result = prime * result + ((arraySpan == null) ? 0 : arraySpan.hashCode());
        result = prime * result + Boolean.hashCode(linkExternalHubs);
        result = prime * result + Boolean.hashCode(replaceCribsWithProxies);
        result = prime * result + ((interfaceCopyMode == null) ? 0 : interfaceCopyMode.hashCode());
        result = prime * result + ((p2pInterfaceCopyMode == null) ? 0 : p2pInterfaceCopyMode.hashCode());
        result = prime * result + Boolean.hashCode(shouldCopyAEPatterns);
        return result;
    }

    @SuppressWarnings("null")
    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null) return false;
        if (getClass() != obj.getClass()) return false;
        MMConfig other = (MMConfig) obj;
        if (action != other.action) return false;
        if (blockSelectMode != other.blockSelectMode) return false;
        if (removeMode != other.removeMode) return false;
        if (placeMode != other.placeMode) return false;
        if (shape != other.shape) return false;
        if (coordA == null) {
            if (other.coordA != null) return false;
        } else if (!coordA.equals(other.coordA)) return false;
        if (coordB == null) {
            if (other.coordB != null) return false;
        } else if (!coordB.equals(other.coordB)) return false;
        if (coordC == null) {
            if (other.coordC != null) return false;
        } else if (!coordC.equals(other.coordC)) return false;
        if (schematic == null) {
            if (other.schematic != null) return false;
        } else if (!schematic.equals(other.schematic)) return false;
        if (keepBlocksInEmptySpace != other.keepBlocksInEmptySpace) return false;
        if (keepManualChanges != other.keepManualChanges) return false;
        if (!placements.equals(other.placements)) return false;
        if (!Objects.equals(cropStart, other.cropStart)) return false;
        if (coordAOffset == null) {
            if (other.coordAOffset != null) return false;
        } else if (!coordAOffset.equals(other.coordAOffset)) return false;
        if (coordBOffset == null) {
            if (other.coordBOffset != null) return false;
        } else if (!coordBOffset.equals(other.coordBOffset)) return false;
        if (coordCOffset == null) {
            if (other.coordCOffset != null) return false;
        } else if (!coordCOffset.equals(other.coordCOffset)) return false;
        if (corners == null) {
            if (other.corners != null) return false;
        } else if (!corners.equals(other.corners)) return false;
        if (edges == null) {
            if (other.edges != null) return false;
        } else if (!edges.equals(other.edges)) return false;
        if (faces == null) {
            if (other.faces != null) return false;
        } else if (!faces.equals(other.faces)) return false;
        if (volumes == null) {
            if (other.volumes != null) return false;
        } else if (!volumes.equals(other.volumes)) return false;
        if (cables == null) {
            if (other.cables != null) return false;
        } else if (!cables.equals(other.cables)) return false;
        if (cableCorners == null) {
            if (other.cableCorners != null) return false;
        } else if (!cableCorners.equals(other.cableCorners)) return false;
        if (cableColour != other.cableColour) return false;
        if (cableHatchA == null) {
            if (other.cableHatchA != null) return false;
        } else if (!cableHatchA.equals(other.cableHatchA)) return false;
        if (cableHatchB == null) {
            if (other.cableHatchB != null) return false;
        } else if (!cableHatchB.equals(other.cableHatchB)) return false;
        if (replaceWhitelist == null) {
            if (other.replaceWhitelist != null) return false;
        } else if (!replaceWhitelist.equals(other.replaceWhitelist)) return false;
        if (replaceWith == null) {
            if (other.replaceWith != null) return false;
        } else if (!replaceWith.equals(other.replaceWith)) return false;
        if (transform == null) {
            if (other.transform != null) return false;
        } else if (!transform.equals(other.transform)) return false;
        if (arraySpan == null) {
            if (other.arraySpan != null) return false;
        } else if (!arraySpan.equals(other.arraySpan)) return false;
        if (linkExternalHubs != other.linkExternalHubs) return false;
        if (replaceCribsWithProxies != other.replaceCribsWithProxies) return false;
        if (interfaceCopyMode != other.interfaceCopyMode) return false;
        if (p2pInterfaceCopyMode != other.p2pInterfaceCopyMode) return false;
        if (shouldCopyAEPatterns != other.shouldCopyAEPatterns) return false;
        return true;
    }
}
