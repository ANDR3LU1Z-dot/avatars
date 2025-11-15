package br.pucpr.authserver.files

import br.pucpr.authserver.users.User
import com.amazonaws.auth.EnvironmentVariableCredentialsProvider
import com.amazonaws.regions.Regions
import com.amazonaws.services.s3.AmazonS3
import com.amazonaws.services.s3.AmazonS3ClientBuilder
import com.amazonaws.services.s3.model.ObjectMetadata
import com.amazonaws.services.s3.transfer.TransferManagerBuilder
import org.apache.juli.logging.Log
import org.slf4j.LoggerFactory
import org.springframework.core.io.InputStreamResource
import org.springframework.core.io.Resource
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile
import java.io.InputStream

@Component
class S3Storage: FileStorage {

    companion object {
        private const val BUCKET = "andreluiz-authserver-public"
    }

    private val s3: AmazonS3 = AmazonS3ClientBuilder.standard()
        .withRegion(Regions.US_EAST_1)
        .withCredentials(EnvironmentVariableCredentialsProvider())
        .build()

    override fun save(user: User, path: String, file: MultipartFile): String {
        val contentType = file.contentType!!
        val transferManager = TransferManagerBuilder.standard()
            .withS3Client(s3)
            .build()

        val meta = ObjectMetadata()
        meta.contentType = contentType
        meta.contentLength = file.size
        meta.userMetadata["userId"] = "${user.id}"
        meta.userMetadata["originalFilename"] = file.originalFilename

        transferManager
            .upload(BUCKET, path, file.inputStream, meta)
            .waitForUploadResult()

        return path
    }

    override fun load(path: String): Resource? = InputStreamResource(
        s3.getObject(BUCKET, path.replace("!", "/")).objectContent
    )

    override fun urlFor(path: String) = "https://$BUCKET.s3.amazonaws.com/$path"
    override fun saveFromStream(user: User, path: String, inputStream: InputStream, contentType: String): String {
        val transferManager = TransferManagerBuilder.standard()
            .withS3Client(s3)
            .build()

        try {
            val meta = ObjectMetadata()
            meta.contentType = contentType
            meta.contentLength = inputStream.available().toLong()
            meta.userMetadata["userId"] = "${user.id}"
            meta.userMetadata["source"] = "auto-generated"
            meta.userMetadata["generatedAt"] = java.time.Instant.now().toString()

            LoggerFactory.getLogger("📤 Upload S3: $path (${meta.contentLength} bytes)")

            val upload = transferManager.upload(BUCKET, path, inputStream, meta)
            val result = upload.waitForUploadResult()

            LoggerFactory.getLogger("✅ Upload S3 concluído: ${result.key}")
            return path
        } finally {
            transferManager.shutdownNow(false)
        }
    }
}