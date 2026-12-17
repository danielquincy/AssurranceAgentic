import { afterRenderEffect, Component, computed, ElementRef, inject, viewChild } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { map } from 'rxjs';
import { Chincheta } from '../chincheta/chincheta';
import { Conversacion } from '../modelos/conversacion';
import { ConversacionesService } from '../servicios/conversaciones.service';
import { SesionService } from '../servicios/sesion.service';
import { formatearMensaje } from '../utilidades/formato-mensaje';

@Component({
  selector: 'app-chat',
  imports: [RouterLink, Chincheta],
  templateUrl: './chat.html',
})
export class Chat {
  private readonly ruta = inject(ActivatedRoute);
  private readonly conversaciones = inject(ConversacionesService);
  private readonly sesion = inject(SesionService);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly hilo = viewChild<ElementRef<HTMLElement>>('hilo');
  private readonly id = toSignal(this.ruta.paramMap.pipe(map((params) => params.get('id'))), {
    initialValue: this.ruta.snapshot.paramMap.get('id'),
  });

  protected readonly conversacion = computed(() => this.conversaciones.obtener(this.id()));

  constructor() {
    afterRenderEffect(() => {
      this.conversacion();
      this.sesion.enCurso();
      const elemento = this.hilo()?.nativeElement;
      if (elemento) {
        elemento.scrollTop = elemento.scrollHeight;
      }
    });
  }

  protected fijar(id: string): void {
    this.conversaciones.fijar(id);
  }

  protected escribiendo(conversacion: Conversacion, indice: number): boolean {
    const mensaje = conversacion.mensajes[indice];
    return (
      this.sesion.enCurso() === conversacion.id &&
      indice === conversacion.mensajes.length - 1 &&
      mensaje.rol === 'asistente'
    );
  }

  protected visible(conversacion: Conversacion, indice: number): boolean {
    const mensaje = conversacion.mensajes[indice];
    return (
      mensaje.texto.length > 0 ||
      !!mensaje.estado ||
      !!mensaje.citas?.length ||
      this.escribiendo(conversacion, indice)
    );
  }

  protected nombre(archivo: string): string {
    const partes = archivo.split('/');
    return partes[partes.length - 1] || archivo;
  }

  protected htmlMensaje(texto: string, rol: string): SafeHtml {
    if (rol !== 'asistente') {
      return this.sanitizer.bypassSecurityTrustHtml(escaparTexto(texto));
    }
    return this.sanitizer.bypassSecurityTrustHtml(formatearMensaje(texto));
  }
}

function escaparTexto(valor: string): string {
  return valor
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/\n/g, '<br>');
}
