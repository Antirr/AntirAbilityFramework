package me.antir.abilityframework.builtin.ability.data.asset;

import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.data.asset.DocumentAsset;
import org.bson.BsonDocument;

/** The id and raw body every gen-4 document asset shares; the subclass adds its store and readers. */
public abstract class RawDocumentAsset implements DocumentAsset
{
    protected String id = "";
    protected BsonDocument body = new BsonDocument();

    @Override
    public String getId() {
        return this.id;
    }

    @Override
    public void setId(String id) {
        this.id = id;
    }

    /** The whole authored document, {@code Id} and {@code Parent} included. */
    @Override
    public BsonDocument getBody() {
        return this.body;
    }

    @Override
    public void setBody(BsonDocument body) {
        this.body = body != null ? body : new BsonDocument();
    }

    /** True for {@code "Abstract": true} templates: a Parent for other files, never compiled or granted. */
    public boolean isAbstract() {
        return Bson.bool(this.body, "Abstract", false);
    }

    /** Names the inert replacement installed when a file is removed (indexed slots persist). */
    protected static <A extends RawDocumentAsset> A unknown(A asset, String id)
    {
        asset.id = id != null ? id : "";
        return asset;
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "{" + this.id + "}";
    }
}
