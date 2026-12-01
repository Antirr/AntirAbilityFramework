package me.antir.abilityframework.builtin.itemExtension.data;

import com.hypixel.hytale.protocol.FormattedMessage;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.modules.i18n.I18nModule;
import com.hypixel.hytale.server.core.util.MessageUtil;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Flattens a composed {@link Message} down to the inline markup a {@code .lang} value carries, so a
 * message assembled in Java can be published as a translation rather than written onto an individual
 * stack. This is what lets {@link ItemTypeDisplayBake} put extension text on the item TYPE: a
 * {@code Message} only reaches a client through {@code ItemDisplayMetadata} (per-stack), but a lang
 * value reaches every appearance of the item, creative inventory included.
 *
 * <p>The engine's own language files carry rich markup — {@code <color is="#4ade80">}, {@code <b>},
 * {@code <i>} — and those three are what this emits; underline/strikethrough/monospace have no
 * observed tag and are dropped rather than guessed at, since an unknown tag reaches the player as
 * literal text. A nested {@link Message} parameter is rendered recursively so it keeps its own
 * colour, where the engine's {@code MessageUtil.formatText} would flatten it to plain text.
 *
 * <p>An opening brace in authored text is doubled, because the published value is itself run through
 * {@code formatText} on the way to the client and a lone brace would be eaten as the start of a
 * placeholder. A literal less-than sign in raw text has no known escape and is left alone.
 */
public final class MessageMarkup
{
    private MessageMarkup() {}

    /** Renders {@code message} as a lang-ready markup string, resolving translations in {@code language}. */
    @Nonnull
    public static String render(@Nonnull Message message, @Nonnull String language)
    {
        StringBuilder out = new StringBuilder(64);
        append(out, message.getFormattedMessage(), language);
        return out.toString();
    }

    // ======================== RENDERING ========================
    private static void append(@Nonnull StringBuilder out, @Nullable FormattedMessage msg, @Nonnull String language)
    {
        if (msg == null) return;

        // Opened here, closed in reverse below — each prepend keeps the closers correctly nested.
        String closers = "";
        if (msg.color != null)
        {
            out.append("<color is=\"").append(msg.color).append("\">");
            closers = "</color>" + closers;
        }
        if (Boolean.TRUE.equals(msg.bold))
        {
            out.append("<b>");
            closers = "</b>" + closers;
        }
        if (Boolean.TRUE.equals(msg.italic))
        {
            out.append("<i>");
            closers = "</i>" + closers;
        }

        if (msg.rawText != null)
        {
            out.append(escape(msg.rawText));
        }
        else if (msg.messageId != null)
        {
            I18nModule i18n = I18nModule.get();
            String template = i18n == null ? null : i18n.getMessage(language, msg.messageId);
            // A missing key contributes nothing: emitting the key itself would put
            // "server.items.X.description" into a tooltip, which is worse than an empty line.
            if (template != null) out.append(substitute(template, msg, language));
        }

        if (msg.children != null)
        {
            for (FormattedMessage child : msg.children) append(out, child, language);
        }

        out.append(closers);
    }

    /**
     * Substitutes {@code msg}'s parameters into an already-resolved lang template. The template is
     * markup and is copied through verbatim; only the substituted values are treated as content.
     */
    @Nonnull
    private static String substitute(@Nonnull String template, @Nonnull FormattedMessage msg, @Nonnull String language)
    {
        boolean hasParams = msg.params != null && !msg.params.isEmpty();
        boolean hasMessageParams = msg.messageParams != null && !msg.messageParams.isEmpty();
        if (!hasParams && !hasMessageParams) return template;

        StringBuilder out = new StringBuilder(template.length() + 16);
        int length = template.length();
        for (int i = 0; i < length; i++)
        {
            char ch = template.charAt(i);
            if (ch != '{')
            {
                out.append(ch);
                continue;
            }
            // "{{" is the engine's literal-brace escape; keep it escaped, the client formats this
            // value too and would otherwise read the survivor as the start of a placeholder.
            if (i + 1 < length && template.charAt(i + 1) == '{')
            {
                out.append("{{");
                i++;
                continue;
            }

            int end = matchingBrace(template, i);
            if (end < 0)
            {
                out.append(ch);
                continue;
            }

            String body = template.substring(i + 1, end);
            int comma = body.indexOf(',');
            String key = (comma >= 0 ? body.substring(0, comma) : body).trim();

            FormattedMessage nested = hasMessageParams ? msg.messageParams.get(key) : null;
            if (nested != null)
            {
                append(out, nested, language);
            }
            else
            {
                // Hand the whole placeholder back to the engine so its format/options grammar
                // ({n,number,integer}, {n,plural,...}) behaves here exactly as it does everywhere
                // else — including leaving an unmatched placeholder in place for the client to fill.
                out.append(MessageUtil.formatText(template.substring(i, end + 1), msg.params, null));
            }
            i = end;
        }
        return out.toString();
    }

    /** Index of the closing brace matching the one at {@code open}, honouring nesting, or -1. */
    private static int matchingBrace(@Nonnull String text, int open)
    {
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            char ch = text.charAt(i);
            if (ch == '{') depth++;
            else if (ch == '}' && --depth == 0) return i;
        }
        return -1;
    }

    /** Protects authored text from the placeholder pass the published value still goes through. */
    @Nonnull
    private static String escape(@Nonnull String text)
    {
        return text.indexOf('{') < 0 ? text : text.replace("{", "{{");
    }
}
