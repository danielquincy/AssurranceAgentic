import { computed, Injectable, signal } from '@angular/core';
import { Router } from '@angular/router';
import { ChatService } from './chat.service';
import { ConversacionesService } from './conversaciones.service';

@Injectable({ providedIn: 'root' })
export class SesionService {
  readonly enCurso = signal<string | null>(null);
  readonly consultando = computed(() => this.enCurso() !== null);
  readonly archivoFiltro = signal<string | null>(null);

  private control: AbortController | null = null;
  private generacion = 0;

  constructor(
    private readonly conversaciones: ConversacionesService,
    private readonly chat: ChatService,
    private readonly router: Router,
  ) {}

  async preguntar(texto: string): Promise<void> {
    const limpio = texto.trim();
    if (!limpio || this.consultando()) {
      return;
    }
    const idActual = this.idDesdeUrl();
    const id = idActual ?? this.conversaciones.crear(limpio).id;
    if (idActual) {
      this.conversaciones.continuar(idActual, limpio);
    } else {
      await this.router.navigate(['/c', id]);
    }
    const generacion = ++this.generacion;
    const control = new AbortController();
    this.control = control;
    this.enCurso.set(id);
    try {
      await this.chat.transmitir(
        limpio,
        id,
        this.conversaciones.historialParaServidor(id),
        this.archivoFiltro(),
        (evento) =>
          this.conversaciones.escribirRespuesta(id, evento.texto ?? '', {
            citas: evento.citas,
            estado: evento.estado,
          }),
        control.signal,
      );
    } catch (error) {
      const abortada = error instanceof DOMException && error.name === 'AbortError';
      if (!abortada) {
        this.conversaciones.escribirRespuesta(id, 'No se pudo conectar con el asistente.');
      }
    } finally {
      this.conversaciones.persistir();
      if (this.generacion === generacion) {
        this.control = null;
        this.enCurso.set(null);
      }
    }
  }

  nueva(): void {
    this.abortar();
    void this.router.navigateByUrl('/');
  }

  private abortar(): void {
    this.generacion += 1;
    this.control?.abort();
    this.control = null;
    this.enCurso.set(null);
  }

  private idDesdeUrl(): string | null {
    const coincidencia = this.router.url.match(/^\/c\/([^/?#]+)/);
    return coincidencia ? decodeURIComponent(coincidencia[1]) : null;
  }
}
