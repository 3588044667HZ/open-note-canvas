package com.opennote.canvas.library

import org.xml.sax.SAXNotRecognizedException
import javax.xml.parsers.SAXParser
import javax.xml.parsers.SAXParserFactory

/**
 * Mimics Android's Harmony SAXParserFactory: setFeature() only records the request and
 * newSAXParser() rejects unsupported features later. Regression guard: DocxMath must not
 * configure Java-only security features on the factory.
 */
class FakeAndroidSaxParserFactory : SAXParserFactory() {
    override fun newSAXParser(): SAXParser {
        val unsupported = features.keys.filter {
            it != NAMESPACES_FEATURE && it != NS_PREFIXES_FEATURE
        }
        if (unsupported.isNotEmpty()) {
            deferredFailure = "unsupported factory feature: ${unsupported.first()}"
            throw SAXNotRecognizedException(deferredFailure)
        }
        val target = delegate ?: throw IllegalStateException("delegate not installed")
        target.isNamespaceAware = isNamespaceAware
        target.isValidating = isValidating
        return target.newSAXParser()
    }

    override fun setFeature(name: String, value: Boolean) {
        features[name] = value
        factoryFeatureCalls++
    }

    override fun getFeature(name: String): Boolean = features[name] ?: false

    companion object {
        const val NAMESPACES_FEATURE = "http://xml.org/sax/features/namespaces"
        const val NS_PREFIXES_FEATURE = "http://xml.org/sax/features/namespace-prefixes"

        private val features = HashMap<String, Boolean>()

        @Volatile
        var delegate: SAXParserFactory? = null

        @Volatile
        var factoryFeatureCalls: Int = 0

        @Volatile
        var deferredFailure: String? = null

        fun reset(target: SAXParserFactory) {
            features.clear()
            delegate = target
            factoryFeatureCalls = 0
            deferredFailure = null
        }

        fun clear() {
            features.clear()
            delegate = null
            factoryFeatureCalls = 0
            deferredFailure = null
        }
    }
}
