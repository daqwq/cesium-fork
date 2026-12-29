package de.yamayaki.cesium.maintenance;

import java.nio.file.Path;

/**
 * What a maintenance task works on: the player storage root, the world directory, and the dimensions.
 *
 * @param root      player-directory root, i.e. {@code <world>/players} (the player storage resolves
 *                  {@code data}, {@code stats} and {@code advancements} below it)
 * @param worldRoot the world directory itself ({@code <world>}), used to decide whether an open belongs to this
 *                  world. Carried explicitly instead of being sniffed from {@code root}'s file name, which
 *                  misidentified a world whose own directory happens to be called {@code players}.
 * @param levels    the dimensions of the world
 */
public record WorldInfo(Path root, Path worldRoot, DimensionInfo[] levels) {
    /**
     * Convenience for callers that only know the player root (probes, tests, older code): the world directory
     * is assumed to be its parent when the root is named {@code players}, and the root itself otherwise.
     */
    public WorldInfo(final Path root, final DimensionInfo[] levels) {
        this(root, deriveWorldRoot(root), levels);
    }

    private static Path deriveWorldRoot(final Path root) {
        if (root != null && root.getFileName() != null && "players".equals(root.getFileName().toString())) {
            final Path parent = root.getParent();

            if (parent != null) {
                return parent;
            }
        }

        return root;
    }

    public record DimensionInfo(Path path, String name) {}
}
