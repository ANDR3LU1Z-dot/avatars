package br.pucpr.authserver.users

import br.pucpr.authserver.exception.UnsupportedMediaTypeException
import br.pucpr.authserver.files.FileStorage
import br.pucpr.authserver.files.S3Storage
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

@Service
class AvatarService(@Qualifier("fileStorage") val storage: FileStorage) {

    companion object {
        const val FOLDER = "avatars"
        const val DEFAULT_AVATAR = "default.jpg"
        const val BASE_URL_GRAVATAR = "https://api.gravatar.com/v3"
        private val log = LoggerFactory.getLogger(AvatarService::class.java)
    }

    fun save(user: User, avatar: MultipartFile): String =
        try {
            val contentType = avatar.contentType!!
            val extension = when(contentType) {
                "image/jpeg" -> "jpg"
                "image/png" -> "png"
                else -> throw UnsupportedMediaTypeException("jpeg", "png")
            }
            val name = "${user.id}.$extension"
            storage.save(user, "$FOLDER/$name", avatar)
            name
        } catch (exception: Error) {
            log.error("Unable to store avatar of user ${user.id}! Using default.", exception)
            DEFAULT_AVATAR
        }

    fun urlFor(path: String) = storage.urlFor("$FOLDER/$path")
//    fun urlFor(path: String) = "https://d2jkqx5mjk3nqd.cloudfront.net/$FOLDER/$path"

    fun load(name: String) = storage.load(name)

    fun generateAndUploadAvatar(user: User): String {
        log.info("Iniciando geração automática de avatar para: ${user.name} (${user.email})")

        return try {
            val gravatarUrl = getGravatarUrl(user.email)
            log.info("Buscando Gravatar: $gravatarUrl")

            if (isGravatarAvailable(gravatarUrl)) {
                log.info("Gravatar encontrado para ${user.email}")
                downloadAndUploadToS3(gravatarUrl, user, "gravatar")
            } else {
                // 2. Gerar avatar com UI Avatars (fallback conforme requisito)
                log.info("Gravatar não encontrado, usando UI Avatars")
                val uiAvatarUrl = generateUIAvatarUrl(user.name)
                log.info("Gerando UI Avatar: $uiAvatarUrl")
                downloadAndUploadToS3(uiAvatarUrl, user, "ui-avatar")
            }
        } catch (e: Exception) {
            log.error("Erro ao gerar avatar automático: ${e.message}", e)
            // Fallback para avatar padrão em caso de erro
            DEFAULT_AVATAR
        }
    }

    private fun downloadAndUploadToS3(imageUrl: String, user: User, source: String): String {
        var connection: HttpURLConnection? = null
        var inputStream: InputStream? = null

        try {
            log.info("Baixando imagem do $source: $imageUrl")
            connection = URL(imageUrl).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.setRequestProperty("User-Agent", "AuthServer/1.0")
            connection.setRequestProperty("Accept", "image/png,image/*;q=0.8,*/*;q=0.5")

            val responseCode = connection.responseCode
            log.info("Resposta HTTP: $responseCode - Content-Type: ${connection.contentType}")

            if (responseCode != 200) {
                throw RuntimeException("HTTP $responseCode ao baixar imagem do $source")
            }

            inputStream = connection.inputStream
            val outputStream = ByteArrayOutputStream()

            val buffer = ByteArray(4096)
            var bytesRead: Int
            var totalBytes = 0

            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                outputStream.write(buffer, 0, bytesRead)
                totalBytes += bytesRead
            }

            val imageBytes = outputStream.toByteArray()
            outputStream.close()

            log.info("Imagem baixada completamente: $totalBytes bytes")

            if (imageBytes.size < 5000) {
                log.warn("Imagem muito pequena: ${imageBytes.size} bytes - possível problema")
                val contentPreview = String(imageBytes).take(500)
                if (contentPreview.contains("<html") || contentPreview.contains("error")) {
                    log.error("Recebido HTML/erro em vez de imagem: $contentPreview")
                    throw RuntimeException("Resposta não é uma imagem válida")
                }
            }

            val fileName = "${user.id}-${source}-${UUID.randomUUID()}.png"
            val s3Path = "$FOLDER/$fileName"

            log.info("Fazendo upload para S3: $s3Path (${imageBytes.size} bytes)")

            uploadBytesToS3(user, s3Path, imageBytes, "image/png")

            log.info("Avatar salvo no S3: $fileName")
            return fileName

        } catch (e: Exception) {
            log.error("Erro ao processar imagem do $source: ${e.message}", e)
            throw e
        } finally {
            inputStream?.close()
            connection?.disconnect()
        }
    }

    private fun uploadBytesToS3(user: User, path: String, bytes: ByteArray, contentType: String) {
        if (storage is S3Storage) {
            val inputStream = ByteArrayInputStream(bytes)
            storage.saveFromStream(user, path, inputStream, contentType)
        } else {
            throw IllegalStateException("S3Storage não disponível")
        }
    }

    private fun getGravatarUrl(email: String): String {
        val emailHash = hashEmail(email)
        return "$BASE_URL_GRAVATAR/$emailHash?d=404&s=256"
    }

    private fun hashEmail(email: String): String {
        val digest = MessageDigest.getInstance("MD5")
        val hash = digest.digest(email.toLowerCase().trim().toByteArray())
        return hash.joinToString("") { "%02x".format(it) }
    }

    private fun isGravatarAvailable(gravatarUrl: String): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(gravatarUrl).openConnection() as HttpURLConnection
            connection.requestMethod = "HEAD"
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.setRequestProperty("User-Agent", "AuthServer/1.0")
            connection.connect()
            val available = connection.responseCode == 200
            log.debug("Gravatar disponível: $available (HTTP ${connection.responseCode})")
            available
        } catch (e: Exception) {
            log.debug("Gravatar não disponível: ${e.message}")
            false
        } finally {
            connection?.disconnect()
        }
    }

    private fun generateUIAvatarUrl(name: String): String {
        val encodedName = java.net.URLEncoder.encode(name, "UTF-8")

        val colors = listOf(
            "1E88E5",
            "43A047",
            "F4511E",
            "8E24AA",
            "E53935",
            "FB8C00",
            "00897B",
            "3949AB",
            "D81B60",
            "7CB342",
            "5E35B1",
            "039BE5",
            "C0CA33",
            "FDD835",
            "FFB300",
            "E65100"
        )

        val randomIndex = (0 until colors.size).random()
        val randomColor = colors[randomIndex]

        log.info("Cor selecionada: #$randomColor para usuário: $name")

        return "https://ui-avatars.com/api/?name=$encodedName&size=200&background=$randomColor&color=ffffff&bold=true&format=png&length=2"
    }

    fun regenerateAvatar(user: User): String {
        log.info("Regenerando avatar para usuário: ${user.name} (ID: ${user.id})")
        return generateAndUploadAvatar(user)
    }
}