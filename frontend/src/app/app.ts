import { Component, inject, OnInit, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { Chincheta } from './chincheta/chincheta';
import { DocumentoNormativa } from './modelos/normativa';
import { ConversacionesService } from './servicios/conversaciones.service';
import { NormativaService } from './servicios/normativa.service';
import { SesionService } from './servicios/sesion.service';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, Chincheta],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App implements OnInit {
  private readonly router = inject(Router);
  private readonly normativa = inject(NormativaService);
  private readonly url = toSignal(
    this.router.events.pipe(
      filter((evento) => evento instanceof NavigationEnd),
      map(() => this.router.url),
    ),
    { initialValue: this.router.url },
  );
  protected readonly conversaciones = inject(ConversacionesService);
  protected readonly sesion = inject(SesionService);
  protected readonly borrador = signal('');
  protected readonly aviso = signal('');
  protected readonly columnaAbierta = signal(false);
  protected readonly pendienteQuitar = signal<string | null>(null);
  protected readonly leyes = signal<DocumentoNormativa[]>([]);
  protected readonly enVisor = toSignal(
    this.router.events.pipe(
      filter((evento) => evento instanceof NavigationEnd),
      map(() => this.router.url.startsWith('/normativa/ver')),
    ),
    { initialValue: this.router.url.startsWith('/normativa/ver') },
  );

  async ngOnInit(): Promise<void> {
    try {
      this.leyes.set(await this.normativa.catalogo());
    } catch {
      this.leyes.set([]);
    }
  }

  protected nueva(): void {
    this.columnaAbierta.set(false);
    this.sesion.nueva();
  }

  protected fijar(id: string): void {
    this.conversaciones.fijar(id);
  }

  protected quitar(id: string): void {
    if (this.pendienteQuitar() !== id) {
      this.pendienteQuitar.set(id);
      return;
    }
    const activa = this.url().startsWith('/c/' + id);
    this.conversaciones.quitar(id);
    this.pendienteQuitar.set(null);
    if (activa) {
      this.sesion.nueva();
    }
  }

  protected esActiva(id: string): boolean {
    return this.url().startsWith('/c/' + id);
  }

  protected cerrarColumna(): void {
    this.columnaAbierta.set(false);
    this.pendienteQuitar.set(null);
  }

  protected alTecla(evento: KeyboardEvent): void {
    if (evento.key === 'Enter' && !evento.shiftKey) {
      evento.preventDefault();
      void this.enviar();
    }
  }

  protected alEscribir(evento: Event): void {
    const campo = evento.target as HTMLTextAreaElement;
    this.borrador.set(campo.value);
    if (this.aviso()) {
      this.aviso.set('');
    }
  }

  protected alFiltro(evento: Event): void {
    const campo = evento.target as HTMLSelectElement;
    this.sesion.archivoFiltro.set(campo.value || null);
  }

  protected nombre(archivo: string): string {
    const partes = archivo.split('/');
    return partes[partes.length - 1] || archivo;
  }

  protected async enviar(): Promise<void> {
    const texto = this.borrador().trim();
    if (!texto) {
      this.aviso.set('Escribe una pregunta antes de enviarla.');
      return;
    }
    if (this.sesion.consultando()) {
      return;
    }
    this.aviso.set('');
    this.borrador.set('');
    this.columnaAbierta.set(false);
    await this.sesion.preguntar(texto);
  }
}
