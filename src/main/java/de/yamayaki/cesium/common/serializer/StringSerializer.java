package de.yamayaki.cesium.common.serializer;

import de.yamayaki.cesium.api.ISerializer;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

public class StringSerializer implements ISerializer<String> {
    @Override
    public byte @NotNull [] serialize(final @NotNull String input) {
        return input.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Decodes strictly (R73): {@code new String(bytes, UTF_8)} silently replaces malformed input with U+FFFD,
     * so a damaged statistics/advancements value decoded "successfully" into a mangled String: KVDatabase never
     * quarantined its bytes and the next save overwrote the only recoverable copy. A malformed byte sequence is
     * a corrupt record like a malformed NBT value and must throw so the quarantine path keeps the raw bytes.
     */
    @Override
    public @NotNull String deserialize(final byte @NotNull [] input) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(input))
                    .toString();
        } catch (final CharacterCodingException malformed) {
            throw new IOException("Invalid UTF-8 in string record (" + input.length + " bytes)", malformed);
        }
    }
}
