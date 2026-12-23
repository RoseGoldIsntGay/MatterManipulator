package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.util.Objects;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector3i;

/** What a manipulator stores about its loaded schematic. The blocks are in {@link SchematicStore}. */
public class SchematicRef {

    public String id;
    public String name;
    public int sizeX, sizeY, sizeZ;
    /** The corners of the part that's used, in the schematic's own coordinates (inclusive). Null when it's all used. */
    @Nullable
    private Vector3i cropMin, cropMax;

    public SchematicRef() {}

    public SchematicRef(String name, Schematic schematic) {
        this.id = schematic.id;
        this.name = name;
        this.sizeX = schematic.data.width;
        this.sizeY = schematic.data.height;
        this.sizeZ = schematic.data.length;
    }

    public Vector3i getSize() {
        return new Vector3i(sizeX, sizeY, sizeZ);
    }

    public boolean isCropped() {
        return cropMin != null && cropMax != null;
    }

    public Vector3i getMin() {
        return isCropped() ? new Vector3i(cropMin) : new Vector3i();
    }

    public Vector3i getMax() {
        return isCropped() ? new Vector3i(cropMax) : getSize().sub(1, 1, 1);
    }

    /** The size of the part that's used. */
    public Vector3i getCroppedSize() {
        return getMax().sub(getMin()).add(1, 1, 1);
    }

    /** Gets the same schematic with another crop. The corners can be in any order, and get moved inside the schematic. */
    public SchematicRef withCrop(Vector3i a, Vector3i b) {
        Vector3i last = getSize().sub(1, 1, 1);
        Vector3i min = new Vector3i(a).min(b).max(new Vector3i()).min(last);
        Vector3i max = new Vector3i(a).max(b).max(new Vector3i()).min(last);

        SchematicRef ref = withoutCrop();

        if (!min.equals(new Vector3i()) || !max.equals(last)) {
            ref.cropMin = min;
            ref.cropMax = max;
        }

        return ref;
    }

    public SchematicRef withoutCrop() {
        SchematicRef ref = new SchematicRef();
        ref.id = id;
        ref.name = name;
        ref.sizeX = sizeX;
        ref.sizeY = sizeY;
        ref.sizeZ = sizeZ;
        return ref;
    }

    /** Gets this schematic with the crop of an earlier version. Axes that weren't cropped still aren't. */
    public SchematicRef withCropOf(SchematicRef other) {
        if (!other.isCropped()) return withoutCrop();

        Vector3i min = other.getMin(), max = other.getMax(), oldSize = other.getSize(), size = getSize();

        for (int axis = 0; axis < 3; axis++) {
            boolean uncropped = min.get(axis) == 0 && max.get(axis) == oldSize.get(axis) - 1;

            // there's nothing left of the crop when the schematic became too small for it
            if (uncropped || min.get(axis) >= size.get(axis)) {
                min.setComponent(axis, 0);
                max.setComponent(axis, size.get(axis) - 1);
            }
        }

        return withCrop(min, max);
    }

    /** Whether pasting this results in the same blocks. */
    public boolean isSamePaste(SchematicRef other) {
        return Objects.equals(id, other.id) && getMin().equals(other.getMin()) && getMax().equals(other.getMax());
    }

    @Override
    public String toString() {
        return String.format("%s (%dx%dx%d)", name, sizeX, sizeY, sizeZ);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, sizeX, sizeY, sizeZ, cropMin, cropMax);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof SchematicRef other)) return false;

        return Objects.equals(id, other.id) && Objects.equals(name, other.name) &&
            sizeX == other.sizeX &&
            sizeY == other.sizeY &&
            sizeZ == other.sizeZ &&
            Objects.equals(cropMin, other.cropMin) &&
            Objects.equals(cropMax, other.cropMax);
    }
}
