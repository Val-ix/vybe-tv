package io.github.valix.vybe

import android.net.Uri
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mkv.VybeMatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser

/**
 * The normal extractors, except MKV/WebM goes to VybeMatroskaExtractor, which also finds the index
 * (Cues) through a second SeekHead. Files edited in place (e.g. by mkvpropedit) often have that, and
 * Media3 then can't seek or resume in them.
 */
class MkvFixExtractors(private val inner: DefaultExtractorsFactory) : ExtractorsFactory {
    private var subs: SubtitleParser.Factory = DefaultSubtitleParserFactory()
    private var parseSubs = true

    override fun createExtractors(): Array<Extractor> = swap(inner.createExtractors())
    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> = swap(inner.createExtractors(uri, responseHeaders))

    override fun setSubtitleParserFactory(f: SubtitleParser.Factory): ExtractorsFactory { subs = f; inner.setSubtitleParserFactory(f); return this }
    @Deprecated("follows Media3")
    override fun experimentalSetTextTrackTranscodingEnabled(on: Boolean): ExtractorsFactory { parseSubs = on; inner.experimentalSetTextTrackTranscodingEnabled(on); return this }

    private fun swap(a: Array<Extractor>): Array<Extractor> = Array(a.size) { i ->
        if (a[i] is MatroskaExtractor) VybeMatroskaExtractor(subs, if (parseSubs) 0 else VybeMatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA) else a[i]
    }
}
