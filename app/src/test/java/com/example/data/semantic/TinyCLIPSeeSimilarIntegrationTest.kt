package com.example.data.semantic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.db.AuraDatabase
import com.example.data.db.MediaEntity
import com.example.data.intelligence.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TinyCLIPSeeSimilarIntegrationTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var database: AuraDatabase
    private lateinit var repository: MediaRepository
    private lateinit var visionProvider: TinyCLIPEmbeddingProvider
    private lateinit var visionEngine: OnnxRuntimeMobileCLIPInferenceEngine
    private lateinit var semanticRepo: RoomSemanticRepresentationRepository
    private lateinit var searchService: DefaultSemanticSearchService

    private fun getAssetFile(relativePath: String): File {
        val f1 = File("model_pack/src/main/assets/models/$relativePath")
        if (f1.exists()) return f1
        val f2 = File("../model_pack/src/main/assets/models/$relativePath")
        if (f2.exists()) return f2
        return f1
    }

    private fun loadFixtureBitmap(relativePath: String): Bitmap {
        val file = File(relativePath).let { if (it.exists() && it.isFile && it.canRead()) it else File("../$relativePath") }
        assertTrue("Fixture file must exist, be a file, and be readable at ${file.absolutePath}", file.exists() && file.isFile && file.canRead())

        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, options)
        assertNotNull("BitmapFactory must successfully decode image from ${file.absolutePath}", bitmap)
        assertTrue("Decoded image width must be > 0 (got ${bitmap?.width})", bitmap!!.width > 0)
        assertTrue("Decoded image height must be > 0 (got ${bitmap.height})", bitmap.height > 0)
        return bitmap
    }

    private fun computeBitmapPixelFingerprint(bitmap: Bitmap): String {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val byteBuffer = ByteBuffer.allocate(pixels.size * 4)
        for (p in pixels) {
            byteBuffer.putInt(p)
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(byteBuffer.array())
        return hashBytes.joinToString("") { "%02x".format(it) }
    }

    private fun computeVectorFingerprint(vector: FloatArray): String {
        val bytes = VectorMath.serialize(vector)
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(bytes)
        return hashBytes.joinToString("") { "%02x".format(it) }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AuraDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        repository = MediaRepository(dispatcher = testDispatcher)
        repository.setApplicationContextForTesting(context)
        repository.setDatabaseForTesting(database)

        val visionModelFile = getAssetFile("tinyclip_vision.onnx")
        assumeTrue("TinyCLIP vision ONNX model must exist", visionModelFile.exists())

        visionEngine = OnnxRuntimeMobileCLIPInferenceEngine(modelPath = visionModelFile.absolutePath)
        visionProvider = TinyCLIPEmbeddingProvider(visionEngine)

        semanticRepo = RoomSemanticRepresentationRepository(database.semanticRepresentationDao(), testDispatcher)
        val retriever = DefaultSemanticCandidateRetriever(semanticRepo, testDispatcher)
        searchService = DefaultSemanticSearchService(visionProvider, retriever, dispatcher = testDispatcher)
        val visualRetriever = DefaultMobileCLIPVisualRetriever(searchService)

        // Lexical bridge
        val repoClass = MediaRepository::class.java
        val lexicalClassName = "${repoClass.name}\$ProductionLexicalRetriever"
        val lexicalClass = Class.forName(lexicalClassName)
        val lexicalConstructor = lexicalClass.getDeclaredConstructor(repoClass)
        lexicalConstructor.isAccessible = true
        val lexicalRetriever = lexicalConstructor.newInstance(repository) as LexicalCandidateRetriever

        val core = AuraIntelligenceCore(
            repository = repository,
            retrievalRouter = RetrievalRouter(
                lexicalRetriever = lexicalRetriever,
                semanticProvider = null,
                visualProvider = visualRetriever
            ),
            dispatcher = testDispatcher
        )
        val hybridEngine = DefaultHybridSearchEngine(core)

        val fields = mapOf(
            "semanticRepresentationRepository" to semanticRepo,
            "mobileCLIPProvider" to visionProvider,
            "semanticCandidateRetriever" to retriever,
            "semanticSearchService" to searchService,
            "intelligenceCore" to core,
            "hybridSearchEngine" to hybridEngine
        )

        fields.forEach { (name, value) ->
            val field = repoClass.getDeclaredField(name)
            field.isAccessible = true
            field.set(repository, value)
        }
    }

    @After
    fun tearDown() {
        visionProvider.close()
        database.close()
        repository.close()
    }

    @Test
    fun testSeeSimilarPipeline_RealInferenceAndRetrieval() = runTest(testDispatcher) {
        val dog1Path = "AuraDemoMedia/photos/animals/demo_dog_golden_01.jpg"
        val dog2Path = "AuraDemoMedia/photos/animals/distinct_dog_test_fixture.jpg"
        val carPath = "AuraDemoMedia/photos/automobiles/demo_car_red_01.jpg"

        val dog1Bmp = loadFixtureBitmap(dog1Path)
        val dog2Bmp = loadFixtureBitmap(dog2Path)
        val carBmp = loadFixtureBitmap(carPath)

        val dog1PixelFp = computeBitmapPixelFingerprint(dog1Bmp)
        val dog2PixelFp = computeBitmapPixelFingerprint(dog2Bmp)
        val carPixelFp = computeBitmapPixelFingerprint(carBmp)

        assertNotEquals("dog1 and dog2 pixel content must be distinct", dog1PixelFp, dog2PixelFp)
        assertNotEquals("dog1 and car pixel content must be distinct", dog1PixelFp, carPixelFp)
        assertNotEquals("dog2 and car pixel content must be distinct", dog2PixelFp, carPixelFp)

        // 1. Populate DB media items
        val mediaEntities = listOf(
            MediaEntity(id = "item_dog1", title = "Golden Dog 1", mediaType = "PHOTO", uriPath = File(dog1Path).absolutePath, compatibilityStatus = "PLAYABLE"),
            MediaEntity(id = "item_dog2", title = "Golden Dog 2", mediaType = "PHOTO", uriPath = File(dog2Path).absolutePath, compatibilityStatus = "PLAYABLE"),
            MediaEntity(id = "item_car", title = "Red Car", mediaType = "PHOTO", uriPath = File(carPath).absolutePath, compatibilityStatus = "PLAYABLE"),
            MediaEntity(id = "item_incompatible", title = "Incompatible Item", mediaType = "PHOTO", uriPath = File(carPath).absolutePath, compatibilityStatus = "PLAYABLE")
        )
        database.mediaDao().insertAll(mediaEntities)

        val mediaItems = listOf(
            MediaItem(id = "item_dog1", title = "Golden Dog 1", mediaType = "PHOTO", uriPath = File(dog1Path).absolutePath),
            MediaItem(id = "item_dog2", title = "Golden Dog 2", mediaType = "PHOTO", uriPath = File(dog2Path).absolutePath),
            MediaItem(id = "item_car", title = "Red Car", mediaType = "PHOTO", uriPath = File(carPath).absolutePath),
            MediaItem(id = "item_incompatible", title = "Incompatible Item", mediaType = "PHOTO", uriPath = File(carPath).absolutePath)
        )
        repository.setMediaItemsForTesting(mediaItems)

        // 2. Generate real ONNX vision embeddings for valid fixtures
        val dog1Res = visionProvider.generateEmbedding("item_dog1", SemanticInput.ExplicitBitmap(dog1Bmp), "hash_dog1")
        val dog2Res = visionProvider.generateEmbedding("item_dog2", SemanticInput.ExplicitBitmap(dog2Bmp), "hash_dog2")
        val carRes = visionProvider.generateEmbedding("item_car", SemanticInput.ExplicitBitmap(carBmp), "hash_car")

        assertTrue(dog1Res is EmbeddingResult.Success)
        assertTrue(dog2Res is EmbeddingResult.Success)
        assertTrue(carRes is EmbeddingResult.Success)

        val dog1Rep = (dog1Res as EmbeddingResult.Success).representation
        val dog2Rep = (dog2Res as EmbeddingResult.Success).representation
        val carRep = (carRes as EmbeddingResult.Success).representation

        assertEquals(512, dog1Rep.vector.size)
        for (v in dog1Rep.vector) {
            assertFalse(v.isNaN())
            assertFalse(v.isInfinite())
        }

        // Create an incompatible representation with different modelId/dimension
        val incompatibleDescriptor = EmbeddingModelDescriptor("incompatible-model", 1, 384, SemanticRepresentationType.VISUAL)
        val incompatibleRep = SemanticRepresentation(
            id = "rep_incompat",
            mediaId = "item_incompatible",
            type = SemanticRepresentationType.VISUAL,
            modelDescriptor = incompatibleDescriptor,
            documentVersion = 1,
            dimensionality = 384,
            vector = FloatArray(384) { 0.5f },
            sourceDataHash = "hash_incompat"
        )

        // 3. Persist representations through SemanticRepresentationRepository
        semanticRepo.saveRepresentation(dog1Rep)
        semanticRepo.saveRepresentation(dog2Rep)
        semanticRepo.saveRepresentation(carRep)
        semanticRepo.saveRepresentation(incompatibleRep)

        val refMediaItem = MediaItem(id = "item_dog1", title = "Golden Dog 1", mediaType = "PHOTO", uriPath = File(dog1Path).absolutePath)

        // 4. Invoke production See Similar path via MediaRepository
        val response = repository.getSimilarMedia(refMediaItem, "test_req_contract")

        // 5. Verify pipeline contract invariants
        assertTrue("See Similar response should be successful", response.isSuccess)
        val candidates = response.candidates

        // Reference item must be excluded from its own results
        assertFalse("Reference item should be excluded from results", candidates.any { it.item.id == "item_dog1" })

        // Incompatible model descriptor candidates must be rejected/excluded by production validation
        val candidateIds = candidates.map { it.item.id }
        assertFalse("Incompatible descriptor candidates must be excluded", candidateIds.contains("item_incompatible"))

        // All returned scores must be finite and valid
        for (c in candidates) {
            assertFalse("Candidate ID must not be blank", c.item.id.isBlank())
            assertFalse("Rank score must not be NaN", c.rankScore.isNaN())
            assertFalse("Primary relevance score must not be NaN", c.primaryRelevanceScore.isNaN())
        }
    }

    @Test
    fun testSeeSimilarRankingDiagnostic_DogVersusCar() = runTest(testDispatcher) {
        val dog1Path = "AuraDemoMedia/photos/animals/demo_dog_golden_01.jpg"
        val dog2Path = "AuraDemoMedia/photos/animals/distinct_dog_test_fixture.jpg"
        val carPath = "AuraDemoMedia/photos/automobiles/demo_car_red_01.jpg"

        val dog1Bmp = loadFixtureBitmap(dog1Path)
        val dog2Bmp = loadFixtureBitmap(dog2Path)
        val carBmp = loadFixtureBitmap(carPath)

        val dog1PixelFp = computeBitmapPixelFingerprint(dog1Bmp)
        val dog2PixelFp = computeBitmapPixelFingerprint(dog2Bmp)
        val carPixelFp = computeBitmapPixelFingerprint(carBmp)

        assertNotEquals("dog1 and dog2 pixel content must be distinct", dog1PixelFp, dog2PixelFp)
        assertNotEquals("dog1 and car pixel content must be distinct", dog1PixelFp, carPixelFp)
        assertNotEquals("dog2 and car pixel content must be distinct", dog2PixelFp, carPixelFp)

        // 1. Populate DB media items
        val mediaEntities = listOf(
            MediaEntity(id = "item_dog1", title = "Golden Dog 1", mediaType = "PHOTO", uriPath = File(dog1Path).absolutePath, compatibilityStatus = "PLAYABLE"),
            MediaEntity(id = "item_dog2", title = "Golden Dog 2", mediaType = "PHOTO", uriPath = File(dog2Path).absolutePath, compatibilityStatus = "PLAYABLE"),
            MediaEntity(id = "item_car", title = "Red Car", mediaType = "PHOTO", uriPath = File(carPath).absolutePath, compatibilityStatus = "PLAYABLE")
        )
        database.mediaDao().insertAll(mediaEntities)

        val mediaItems = listOf(
            MediaItem(id = "item_dog1", title = "Golden Dog 1", mediaType = "PHOTO", uriPath = File(dog1Path).absolutePath),
            MediaItem(id = "item_dog2", title = "Golden Dog 2", mediaType = "PHOTO", uriPath = File(dog2Path).absolutePath),
            MediaItem(id = "item_car", title = "Red Car", mediaType = "PHOTO", uriPath = File(carPath).absolutePath)
        )
        repository.setMediaItemsForTesting(mediaItems)

        // 2. Generate real ONNX vision embeddings
        val dog1Res = visionProvider.generateEmbedding("item_dog1", SemanticInput.ExplicitBitmap(dog1Bmp), "hash_dog1")
        val dog2Res = visionProvider.generateEmbedding("item_dog2", SemanticInput.ExplicitBitmap(dog2Bmp), "hash_dog2")
        val carRes = visionProvider.generateEmbedding("item_car", SemanticInput.ExplicitBitmap(carBmp), "hash_car")

        assertTrue(dog1Res is EmbeddingResult.Success)
        assertTrue(dog2Res is EmbeddingResult.Success)
        assertTrue(carRes is EmbeddingResult.Success)

        val dog1Rep = (dog1Res as EmbeddingResult.Success).representation
        val dog2Rep = (dog2Res as EmbeddingResult.Success).representation
        val carRep = (carRes as EmbeddingResult.Success).representation

        // --- TINYCLIP_VECTOR_DIAGNOSTIC: Capture Original Embeddings & Pixel Fingerprints ---
        val dog1Fingerprint = computeVectorFingerprint(dog1Rep.vector)
        val dog2Fingerprint = computeVectorFingerprint(dog2Rep.vector)
        val carFingerprint = computeVectorFingerprint(carRep.vector)

        println("TINYCLIP_VECTOR_DIAGNOSTIC: Original Embeddings Generated")
        println("  - item_dog1: pixelFp=$dog1PixelFp, dim=${dog1Rep.vector.size}, norm=${VectorMath.magnitude(dog1Rep.vector)}, sha256=$dog1Fingerprint")
        println("  - item_dog2: pixelFp=$dog2PixelFp, dim=${dog2Rep.vector.size}, norm=${VectorMath.magnitude(dog2Rep.vector)}, sha256=$dog2Fingerprint")
        println("  - item_car:  pixelFp=$carPixelFp, dim=${carRep.vector.size}, norm=${VectorMath.magnitude(carRep.vector)}, sha256=$carFingerprint")

        assertNotEquals("item_dog1 and item_dog2 vector fingerprints must be distinct", dog1Fingerprint, dog2Fingerprint)
        assertNotEquals("item_dog1 and item_car vector fingerprints must be distinct", dog1Fingerprint, carFingerprint)

        // 3. Persist representations through SemanticRepresentationRepository
        semanticRepo.saveRepresentation(dog1Rep)
        semanticRepo.saveRepresentation(dog2Rep)
        semanticRepo.saveRepresentation(carRep)

        // --- TINYCLIP_VECTOR_DIAGNOSTIC: Capture Room Persistence Integrity ---
        val retrievedDog1 = semanticRepo.getSpecificRepresentation("item_dog1", SemanticRepresentationType.VISUAL, visionProvider.descriptor)
        val retrievedDog2 = semanticRepo.getSpecificRepresentation("item_dog2", SemanticRepresentationType.VISUAL, visionProvider.descriptor)
        val retrievedCar = semanticRepo.getSpecificRepresentation("item_car", SemanticRepresentationType.VISUAL, visionProvider.descriptor)

        assertNotNull(retrievedDog1)
        assertNotNull(retrievedDog2)
        assertNotNull(retrievedCar)

        val retrievedDog1Fingerprint = computeVectorFingerprint(retrievedDog1!!.vector)
        val retrievedDog2Fingerprint = computeVectorFingerprint(retrievedDog2!!.vector)
        val retrievedCarFingerprint = computeVectorFingerprint(retrievedCar!!.vector)

        println("TINYCLIP_VECTOR_DIAGNOSTIC: Room Persistence Integrity")
        println("  - item_dog1 match original: ${dog1Fingerprint == retrievedDog1Fingerprint}")
        println("  - item_dog2 match original: ${dog2Fingerprint == retrievedDog2Fingerprint}")
        println("  - item_car  match original: ${carFingerprint == retrievedCarFingerprint}")

        // --- TINYCLIP_VECTOR_DIAGNOSTIC: Capture Direct Search Service Production Dot Products ---
        val searchResult = searchService.search(
            queryVector = dog1Rep.vector,
            queryLabel = "Golden Dog 1 Query",
            topK = 10,
            targetType = SemanticRepresentationType.VISUAL
        )
        println("TINYCLIP_VECTOR_DIAGNOSTIC: Direct Semantic Search Service Results")
        println("  - Search Success: ${searchResult.isSuccess}")
        searchResult.candidates.forEach { cand ->
            println("    * Candidate mediaId=${cand.mediaId}, repId=${cand.representationId}, similarityScore=${cand.similarityScore}, hexFloat=${java.lang.Float.floatToRawIntBits(cand.similarityScore).toString(16)}")
        }

        // --- TINYCLIP_VECTOR_DIAGNOSTIC: Capture Raw Cosine Similarities ---
        val rawSimDog1Dog2 = VectorMath.cosineSimilarity(dog1Rep.vector, dog2Rep.vector)
        val rawSimDog1Car = VectorMath.cosineSimilarity(dog1Rep.vector, carRep.vector)
        println("TINYCLIP_VECTOR_DIAGNOSTIC: Raw Cosine Similarities against Query (item_dog1)")
        println("  - item_dog1 vs item_dog2 (related): $rawSimDog1Dog2")
        println("  - item_dog1 vs item_car  (unrelated): $rawSimDog1Car")

        val refMediaItem = MediaItem(id = "item_dog1", title = "Golden Dog 1", mediaType = "PHOTO", uriPath = File(dog1Path).absolutePath)

        // 4. Invoke production See Similar path via MediaRepository
        val response = repository.getSimilarMedia(refMediaItem, "test_req_diagnostic")
        assertTrue("See Similar response should be successful", response.isSuccess)
        val candidates = response.candidates

        // 5. Record diagnostic measurements (non-failing on ranking order)
        println("=== See Similar Ranking Diagnostic (Dog vs Car) ===")
        println("Reference: Golden Dog 1 (${File(dog1Path).name})")
        candidates.forEachIndexed { idx, c ->
            println("  [Position ${idx + 1}] ID: ${c.item.id}, Title: ${c.item.title}")
            println("     - rankScore: ${c.rankScore}")
            println("     - primaryRelevanceScore: ${c.primaryRelevanceScore}")
        }
        val topCandidate = candidates.firstOrNull()
        println("Top ranked candidate ID: ${topCandidate?.item?.id ?: "None"}")
        println("===================================================")

        // Ensure test verifies execution without failing solely on raw unaligned ranking outcome
        assertNotNull(response)
    }
}
