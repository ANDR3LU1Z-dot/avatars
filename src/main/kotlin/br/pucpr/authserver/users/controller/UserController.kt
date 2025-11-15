package br.pucpr.authserver.users.controller

import br.pucpr.authserver.exception.ForbiddenException
import br.pucpr.authserver.security.UserToken
import br.pucpr.authserver.users.SortDir
import br.pucpr.authserver.users.UserService
import br.pucpr.authserver.users.controller.requests.CreateUserRequest
import br.pucpr.authserver.users.controller.requests.LoginRequest
import br.pucpr.authserver.users.controller.requests.PatchUserRequest
import br.pucpr.authserver.users.controller.responses.UserResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import kotlin.math.log

@RestController
@RequestMapping("/users")
class UserController(val service: UserService) {
//    @PostMapping
//    fun insert(@Valid @RequestBody user: CreateUserRequest) =
//        service.insert(user.toUser())
//            .let{service.toResponse(it)}
//            .let { ResponseEntity.status(HttpStatus.CREATED).body(it) }

    @PostMapping
    @PreAuthorize("permitAll()")
    fun insert(@Valid @RequestBody user: CreateUserRequest): ResponseEntity<UserResponse> {
        println("✅✅✅ CHEGOU NO POST /users - ${user.email}")
        val newUser = service.insert(user.toUser())
        println("✅✅✅ USUÁRIO CRIADO - ID: ${newUser.id}")
        val avatarFileName = service.generateAutoAvatar(newUser)
        println("✅✅✅ AVATAR GERADO - $avatarFileName")
        newUser.avatar = avatarFileName
        val userWithAvatar = service.repository.save(newUser)

        return service.toResponse(userWithAvatar)
            .let { ResponseEntity.status(HttpStatus.CREATED).body(it) }
    }

    @SecurityRequirement(name="AuthServer")
    @PreAuthorize("permitAll()")
    @PatchMapping("/{id}")
    fun update(
        @PathVariable id: Long,
        @Valid @RequestBody request: PatchUserRequest,
        auth: Authentication
    ): ResponseEntity<UserResponse> {
        val token = auth.principal as? UserToken ?: throw ForbiddenException()
        if (token.id != id && !token.isAdmin) throw ForbiddenException()

        return service.update(id, request.name!!)
            ?.let{service.toResponse(it)}
            ?.let { ResponseEntity.ok(it) }
            ?: ResponseEntity.noContent().build()
    }

    @GetMapping
    fun list(@RequestParam sortDir: String? = null, @RequestParam role: String? = null) =
        if (role == null) {
            service.findAll(SortDir.findOrThrow(sortDir ?: "ASC"))
        } else {
            service.findByRole(role.uppercase())
        }.map { service.toResponse(it) }.let { ResponseEntity.ok(it) }

    @GetMapping("/{id}")
    fun getById(@PathVariable id: Long) =
        service.findByIdOrNull(id)
            ?.let{service.toResponse(it)}
            ?.let { ResponseEntity.ok(it) }
            ?: ResponseEntity.notFound().build()

    @SecurityRequirement(name="AuthServer")
    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseEntity<Void> =
        if (service.delete(id)) ResponseEntity.ok().build()
        else ResponseEntity.notFound().build()

    @PutMapping("/{id}/roles/{role}")
    fun grant(@PathVariable id: Long, @PathVariable role: String): ResponseEntity<Void> =
        if (service.addRole(id, role.uppercase())) {
            ResponseEntity.ok().build()
        } else {
            ResponseEntity.noContent().build()
        }

    @PostMapping("/login")
    fun login(@Valid @RequestBody login: LoginRequest) =
        service.login(login.email!!, login.password!!)
            ?.let { ResponseEntity.ok(it) }
            ?: ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()

    @SecurityRequirement(name="AuthServer")
    @PreAuthorize("permitAll()")
    @PutMapping("/{id}/avatar", consumes = ["multipart/form-data"])
    fun uploadAvatar(@PathVariable id: Long, @RequestParam avatar: MultipartFile) =
        service.saveAvatar(id, avatar)
            .also { ResponseEntity.ok().build<Void>() }

    @SecurityRequirement(name="AuthServer")
    @DeleteMapping("/{id}/avatar")
    fun deleteAvatar(@PathVariable id: Long, auth: Authentication): ResponseEntity<Void> {
        val token = auth.principal as? UserToken ?: throw ForbiddenException()
        if (token.id != id && !token.isAdmin) throw ForbiddenException()

        val user = service.findByIdOrThrow(id)

        // Regenera o avatar seguindo as regras: Gravatar → UI Avatars → S3
        val newAvatar = service.regenerateAvatar(user)
        user.avatar = newAvatar
        service.repository.save(user)

//        log.info("Avatar regenerado para usuário ${user.id}. Novo arquivo: $newAvatar")
        return ResponseEntity.ok().build()
    }

}