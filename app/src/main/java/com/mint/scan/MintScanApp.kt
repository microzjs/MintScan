package com.mint.scan

import android.app.Application
import com.mint.scan.data.local.MintScanDatabase
import com.mint.scan.data.local.PrivacyPreferencesRepository
import com.mint.scan.data.local.PrivateStorageManager
import com.mint.scan.data.repository.DocumentRepository
import com.mint.scan.domain.ocr.OfflineOcrEngine
import com.mint.scan.domain.vision.DocumentVisionEngine
import com.mint.scan.domain.vision.GoogleScannerManager
import com.mint.scan.domain.vision.NeuralDocumentDetector
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class MintScanApp : Application() {

    lateinit var database: MintScanDatabase
        private set

    lateinit var storage: PrivateStorageManager
        private set

    lateinit var privacyPreferences: PrivacyPreferencesRepository
        private set

    lateinit var ocrEngine: OfflineOcrEngine
        private set

    lateinit var neuralDetector: NeuralDocumentDetector
        private set

    lateinit var googleScannerManager: GoogleScannerManager
        private set

    lateinit var documentRepository: DocumentRepository
        private set

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        DocumentVisionEngine.ensureInitialized()

        database = MintScanDatabase.getInstance(this)
        storage = PrivateStorageManager(this)
        privacyPreferences = PrivacyPreferencesRepository(this)
        ocrEngine = OfflineOcrEngine(this)
        neuralDetector = NeuralDocumentDetector(this)
        googleScannerManager = GoogleScannerManager(this)
        documentRepository = DocumentRepository(
            context = this,
            dao = database.documentDao(),
            storage = storage,
            ocrEngine = ocrEngine,
            neuralDetector = neuralDetector
        )

        storage.clearShareStagingCache()
    }
}
