package me.antir.abilityframework.builtin.ability3.codec;

import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.codecs.array.LongArrayCodec;
import org.bson.BsonArray;
import org.bson.BsonValue;

import javax.annotation.Nonnull;

/**
 * LongArrayCodec whose decode accepts any BSON numeric type. The engine codec demands
 * INT64 per element, but the player-data disk round-trip minimizes small values to
 * INT32 — a persisted long[] containing 0 then fails to decode forever, which aborts
 * "player adding to universe" and locks the player out of the world (hit live with
 * AbilityCooldowns.ChargeReadyAtMs). Encoding is inherited (always INT64); only reads are
 * lenient, so already-minimized saves heal on next load.
 */
public class LenientLongArrayCodec extends LongArrayCodec
{
    public static final LenientLongArrayCodec INSTANCE = new LenientLongArrayCodec();

    @Override
    public long[] decode(@Nonnull BsonValue bsonValue, ExtraInfo extraInfo)
    {
        BsonArray array = bsonValue.asArray();
        long[] longs = new long[array.size()];
        for (int i = 0; i < longs.length; i++) {
            longs[i] = array.get(i).asNumber().longValue();
        }
        return longs;
    }
}
