package com.seguridadsocial.asistente.normativa;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/v1/normativa")
public class NormativaController {

    private final NormativaCatalogoService catalogoService;
    private final NormativaBusquedaService busquedaService;
    private final FuentesPathResolver pathResolver;
    private final NormativaMetricas metricas;

    public NormativaController(
            NormativaCatalogoService catalogoService,
            NormativaBusquedaService busquedaService,
            FuentesPathResolver pathResolver,
            NormativaMetricas metricas) {
        this.catalogoService = catalogoService;
        this.busquedaService = busquedaService;
        this.pathResolver = pathResolver;
        this.metricas = metricas;
    }

    @GetMapping
    public Flux<DocumentoNormativa> catalogo() {
        return catalogoService.catalogo();
    }

    @GetMapping("/fragmentos")
    public Flux<FragmentoNormativa> fragmentos(@RequestParam String archivo) {
        String limpio = normalizar(archivo);
        if (!FuentesPathResolver.rutaSegura(limpio)) {
            return Flux.error(new ResponseStatusException(HttpStatus.NOT_FOUND));
        }
        return catalogoService.fragmentos(limpio);
    }

    @GetMapping("/archivo")
    public Mono<ResponseEntity<Resource>> archivo(@RequestParam String archivo) {
        String limpio = normalizar(archivo);
        return Mono.justOrEmpty(pathResolver.resolver(limpio))
                .map(path -> {
                    metricas.registrarAperturaOriginal();
                    String nombre = path.getFileName().toString().toLowerCase();
                    MediaType tipo = nombre.endsWith(".pdf")
                            ? MediaType.APPLICATION_PDF
                            : (nombre.endsWith(".png") ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG);
                    return ResponseEntity.ok()
                            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + path.getFileName() + "\"")
                            .contentType(tipo)
                            .body((Resource) new FileSystemResource(path));
                })
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    @GetMapping("/buscar")
    public Flux<FragmentoNormativa> buscar(
            @RequestParam String q,
            @RequestParam(required = false) String archivo) {
        if (!StringUtils.hasText(q)) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "La consulta es obligatoria."));
        }
        String filtro = StringUtils.hasText(archivo) ? normalizar(archivo) : null;
        if (filtro != null && !FuentesPathResolver.rutaSegura(filtro)) {
            return Flux.error(new ResponseStatusException(HttpStatus.NOT_FOUND));
        }
        return busquedaService.buscar(q.trim(), filtro);
    }

    private String normalizar(String valor) {
        return valor == null ? "" : valor.trim().replace('\\', '/');
    }
}
