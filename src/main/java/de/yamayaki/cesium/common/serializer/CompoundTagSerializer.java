package de.yamayaki.cesium.common.serializer;

import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import de.yamayaki.cesium.MCHelper;
import de.yamayaki.cesium.api.IScannable;
import de.yamayaki.cesium.api.ISerializer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StreamTagVisitor;
import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;

public class CompoundTagSerializer implements ISerializer<CompoundTag>, IScannable<StreamTagVisitor> {
    @Override
    public byte @NotNull [] serialize(final @NotNull CompoundTag input) throws IOException {
        final ByteArrayDataOutput output = ByteStreams.newDataOutput(2048);

        MCHelper.writeNbt(output, input);

        return output.toByteArray();
    }

    @Override
    public @NotNull CompoundTag deserialize(final byte @NotNull [] input) throws IOException {
        // L13: NbtIo.read consumes exactly one tag and leaves the rest of the stream untouched, so a
        // value whose prefix is valid NBT followed by garbage used to deserialize as the prefix alone and
        // be accepted as a legitimate record. Refuse anything that does not consume the whole payload -
        // a stored chunk/player value is written by this same serializer and therefore always consumes
        // every byte it was given.
        final java.io.DataInputStream stream = new java.io.DataInputStream(new java.io.ByteArrayInputStream(input));

        try {
            final CompoundTag tag = MCHelper.readNbt(stream);

            if (stream.available() != 0) {
                throw new IOException("The stored value has " + stream.available()
                        + " trailing byte(s) after its NBT tag; refusing to accept a truncated value");
            }

            return tag;
        } finally {
            stream.close();
        }
    }

    @Override
    public void scan(final byte @NotNull [] input, final @NotNull StreamTagVisitor scanner) throws IOException {
        // NbtIo.parse consumes one root tag and ignores any trailing bytes. deserialize() and C2ME's parseRaw
        // already reject a valid prefix followed by garbage; scan() (used by scanChunk / KVDatabase.scan) did
        // not, so a damaged record could be rejected on load yet silently accepted by a scan. Match both other
        // paths so the same corruption is quarantined here too.
        // R74: NbtIo.parse stops at the first byte when the visitor HALTs on the root entry (CollectFields does
        // that for a non-compound root), so a 1-byte corrupt value was fully "consumed" and accepted by scan()
        // although deserialize() rejects it. Require the compound root tag up front, like NbtIo.read.
        if (input.length < 1 || (input[0] & 0xFF) != 10) {
            throw new IOException("Root tag must be a named compound tag (found "
                    + (input.length < 1 ? "no tag" : "type " + (input[0] & 0xFF)) + ")");
        }

        final DataInputStream stream = new DataInputStream(new ByteArrayInputStream(input));

        try {
            MCHelper.parseNbt(stream, scanner);

            if (stream.available() != 0) {
                throw new IOException("The stored value has " + stream.available()
                        + " trailing byte(s) after its NBT tag; refusing to scan a truncated value");
            }
        } finally {
            stream.close();
        }
    }
}
