package com.arabai.quranauto.playback

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Reads downloaded surahs (file://) straight from disk and everything else through the
 * streaming cache, so offline files aren't copied a second time into the cache.
 */
@UnstableApi
class LocalOrCachedDataSource(
    private val local: DataSource,
    private val cached: DataSource,
) : DataSource {
    private var current: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        local.addTransferListener(transferListener)
        cached.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val ds = if (dataSpec.uri.scheme == "file") local else cached
        current = ds
        return ds.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        current?.read(buffer, offset, length) ?: error("read before open")

    override fun getUri(): Uri? = current?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()

    override fun close() {
        try { current?.close() } finally { current = null }
    }

    class Factory(private val local: DataSource.Factory, private val cached: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            LocalOrCachedDataSource(local.createDataSource(), cached.createDataSource())
    }
}
