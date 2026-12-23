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
    /** Versions count more than once when separate parts of them were pasted. */
    private static final int MAX_PARTS = 16;

    /** Where the schematic's first block goes, even when it's cropped away. */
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
        if (isUnfinishedVersion(ref)) addVersion(latest);

        latest = ref;
    }

    /** Called when everything in a schematic was pasted here. */
    public void finish(SchematicRef ref) {
        if (latest != null && latest.isSamePaste(ref)) addVersion(ref);
    }

    /**
     * Whether the last paste has to count as a version even though it may not have been finished.
     * That's not the case when only its crop was changed since, as what it didn't get to may still be the terrain.
     */
    private boolean isUnfinishedVersion(SchematicRef next) {
        if (latest == null || latest.isSamePaste(next)) return false;

        return !latest.id.equals(next.id) || versions.stream().anyMatch(version -> !version.id.equals(next.id));
    }

    private void addVersion(SchematicRef ref) {
        // pasting one part after another adds up, but the parts are only next to each other when there's a single copy
        if (orDefault(arraySpan).equals(new Vector3i())) {
            for (int i = 0; i < versions.size(); i++) {
                SchematicRef merged = merge(versions.get(i), ref);

                if (merged == null) continue;

                ref = merged;
                versions.remove(i);
                // it may fit together with one that was skipped now
                i = -1;
            }
        } else {
            SchematicRef added = ref;
            versions.removeIf(version -> version.isSamePaste(added));
        }

        versions.add(ref);

        while (versions.size() > MAX_PARTS || versions.stream().map(version -> version.id).distinct().count() > MAX_VERSIONS)
            versions.remove(0);
    }

    /** @return both parts of the same schematic as one, or null when that isn't a box */
    @Nullable
    private static SchematicRef merge(SchematicRef a, SchematicRef b) {
        if (!a.id.equals(b.id)) return null;

        Vector3i minA = a.getMin(), maxA = a.getMax(), minB = b.getMin(), maxB = b.getMax();
        Vector3i min = new Vector3i(minA).min(minB), max = new Vector3i(maxA).max(maxB);

        boolean aIsAll = min.equals(minA) && max.equals(maxA);
        boolean bIsAll = min.equals(minB) && max.equals(maxB);
        int different = 0;

        for (int axis = 0; axis < 3; axis++) {
            if (minA.get(axis) == minB.get(axis) && maxA.get(axis) == maxB.get(axis)) continue;

            different++;

            // there's a gap between them
            if (Math.max(minA.get(axis), minB.get(axis)) > Math.min(maxA.get(axis), maxB.get(axis)) + 1) return null;
        }

        return aIsAll || bIsAll || different <= 1 ? b.withCrop(min, max) : null;
    }

    /**
     * Gets the versions that blocks here may be from.
     *
     * @param ref The schematic that's about to be pasted. When it's still being pasted for the first time this is empty,
     *        since the blocks it hasn't replaced yet aren't changes made by the player.
     */
    public List<SchematicRef> getVersionsBefore(SchematicRef ref) {
        List<SchematicRef> out = new ArrayList<>(versions);

        if (isUnfinishedVersion(ref) && out.stream().noneMatch(version -> version.isSamePaste(latest))) out.add(latest);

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
