package com.recursive_pineapple.matter_manipulator.common.schematic;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.recursive_pineapple.matter_manipulator.common.items.manipulator.Location;
import com.recursive_pineapple.matter_manipulator.common.items.manipulator.Transform;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector3i;

/** Which versions of a schematic were pasted somewhere. See {@link SchematicUpdate} for what it's used for. */
public class SchematicPlacement {

    /** The older ones only matter for blocks that later versions didn't get to replacing. */
    private static final int MAX_VERSIONS = 4;

    public Location location;
    @Nullable
    public Transform transform;
    @Nullable
    public Vector3i arraySpan;

    /** The last one that was pasted, which may not have been finished. */
    public SchematicRef latest;
    /** The ones that were finished or replaced by a newer one, oldest first. */
    public List<SchematicRef> versions = new ArrayList<>();

    public SchematicPlacement() {}

    public SchematicPlacement(Location location, @Nullable Transform transform, @Nullable Vector3i arraySpan) {
        this.location = location.clone();
        this.transform = transform == null ? null : transform.copy();
        this.arraySpan = arraySpan == null ? null : new Vector3i(arraySpan);
    }

    public boolean isAt(Location location, @Nullable Transform transform, @Nullable Vector3i arraySpan) {
        return Objects.equals(this.location, location) && orDefault(this.transform).isSameAs(orDefault(transform)) &&
            orDefault(this.arraySpan).equals(orDefault(arraySpan));
    }

    private static Transform orDefault(Transform transform) {
        return transform == null ? new Transform() : transform;
    }

    private static Vector3i orDefault(Vector3i arraySpan) {
        return arraySpan == null ? new Vector3i() : arraySpan;
    }

    /** Called when a schematic starts being pasted here. */
    public void start(SchematicRef ref) {
        if (latest != null && !latest.id.equals(ref.id)) addVersion(latest);

        latest = ref;
    }

    /** Called when everything in a schematic was pasted here. */
    public void finish(SchematicRef ref) {
        if (latest != null && latest.id.equals(ref.id)) addVersion(ref);
    }

    private void addVersion(SchematicRef ref) {
        versions.removeIf(version -> version.id.equals(ref.id));
        versions.add(ref);

        while (versions.size() > MAX_VERSIONS)
            versions.remove(0);
    }

    /**
     * Gets the versions that blocks here may be from.
     *
     * @param ref The schematic that's about to be pasted. When it's still being pasted for the first time this is empty,
     *        since the blocks it hasn't replaced yet aren't changes made by the player.
     */
    public List<SchematicRef> getVersionsBefore(SchematicRef ref) {
        List<SchematicRef> out = new ArrayList<>(versions);

        if (latest != null && !latest.id.equals(ref.id) && out.stream().noneMatch(version -> version.id.equals(latest.id))) out.add(latest);

        return out;
    }

    @Override
    public int hashCode() {
        return Objects.hash(location, arraySpan, latest, versions);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof SchematicPlacement other)) return false;

        return isAt(other.location, other.transform, other.arraySpan) && Objects.equals(latest, other.latest) &&
            Objects.equals(versions, other.versions);
    }
}
