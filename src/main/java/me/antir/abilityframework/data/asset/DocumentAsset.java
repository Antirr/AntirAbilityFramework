package me.antir.abilityframework.data.asset;

import com.hypixel.hytale.assetstore.JsonAsset;
import org.bson.BsonDocument;

/**
 * An asset that IS its authored document.
 *
 * <p>Both authored things the framework loads — an ability and a marker — keep the document the author
 * wrote rather than projecting it onto Java fields, because the grammar dispatches on author-chosen
 * keys and a projection would freeze the vocabulary at whatever shipped. This interface is the little
 * that {@link AbilityAssetCodec} needs to do that for either of them: the body and the id.
 *
 * <p>It exists so there is ONE codec rather than one per document kind. Pack layering, hot reload and
 * {@code Parent} inheritance are the same problem whatever the document describes, and a second copy
 * of the merge is a second place for the two to disagree about what a parent means.
 *
 * <h2>No {@code AssetExtraInfo.Data}</h2>
 * A document asset carries none, and {@link AbilityAssetCodec#getData} answers null — which the
 * interface permits and every engine call site guards. Nothing here needs one: the parent key is
 * already in the body (and the codec re-encodes the body verbatim), no document asset declares
 * contained assets, and tags are read off the body and interned by the compiler rather than fed to
 * the engine's tag machinery.
 *
 * <p>The one capability that costs is the asset map's tag-to-asset reverse index, which the store
 * builds from that data and would therefore leave empty. {@code ProgramRegistry} publishes its own
 * over the COMPILED tags instead, which is both what every other reader uses and the only form that
 * sees the prefix expansion.
 */
public interface DocumentAsset extends JsonAsset<String>
{
    void setId(String id);

    BsonDocument getBody();

    void setBody(BsonDocument body);
}
