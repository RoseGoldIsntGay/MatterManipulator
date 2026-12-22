package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.util.Objects;

/** What a manipulator stores about its loaded schematic. The blocks are in {@link SchematicStore}. */
public class SchematicRef {

    public String id;
    public String name;
    public int sizeX, sizeY, sizeZ;

    public SchematicRef() {}

    public SchematicRef(String name, Schematic schematic) {
        this.id = schematic.id;
        this.name = name;
        this.sizeX = schematic.data.width;
        this.sizeY = schematic.data.height;
        this.sizeZ = schematic.data.length;
    }

    @Override
    public String toString() {
        return String.format("%s (%dx%dx%d)", name, sizeX, sizeY, sizeZ);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, sizeX, sizeY, sizeZ);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof SchematicRef other)) return false;

        return Objects.equals(id, other.id) && Objects.equals(name, other.name) &&
            sizeX == other.sizeX &&
            sizeY == other.sizeY &&
            sizeZ == other.sizeZ;
    }
}
