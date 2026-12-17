import { computed, Injectable, signal } from '@angular/core';
import { Cita, Conversacion, Mensaje, tituloDesde } from '../modelos/conversacion';

const CLAVE = 'asistente-bi.conversaciones';

@Injectable({ providedIn: 'root' })
export class ConversacionesService {
  readonly conversaciones = signal<Conversacion[]>(this.cargar());
  readonly fijadas = computed(() => this.conversaciones().filter((item) => item.fijada).sort(porFecha));
  readonly recientes = computed(() => this.conversaciones().filter((item) => !item.fijada).sort(porFecha));

  obtener(id: string | null): Conversacion | undefined {
    return this.conversaciones().find((item) => item.id === id);
  }

  crear(pregunta: string): Conversacion {
    const conversacion: Conversacion = {
      id: crypto.randomUUID(),
      titulo: tituloDesde(pregunta),
      fijada: false,
      actualizada: Date.now(),
      mensajes: [
        { rol: 'usuario', texto: pregunta },
        { rol: 'asistente', texto: '' },
      ],
    };
    this.conversaciones.update((lista) => [conversacion, ...lista]);
    this.persistir();
    return conversacion;
  }

  continuar(id: string, pregunta: string): void {
    this.conversaciones.update((lista) =>
      lista.map((item) =>
        item.id === id
          ? {
              ...item,
              actualizada: Date.now(),
              mensajes: [
                ...item.mensajes,
                { rol: 'usuario' as const, texto: pregunta },
                { rol: 'asistente' as const, texto: '' },
              ],
            }
          : item,
      ),
    );
    this.persistir();
  }

  escribirRespuesta(
    id: string,
    texto: string,
    extras?: { citas?: Cita[]; estado?: string },
  ): void {
    this.conversaciones.update((lista) =>
      lista.map((item) => {
        if (item.id !== id) {
          return item;
        }
        const mensajes = item.mensajes.map((mensaje, indice) =>
          indice === item.mensajes.length - 1 && mensaje.rol === 'asistente'
            ? {
                ...mensaje,
                texto,
                citas: extras?.citas ?? mensaje.citas,
                estado: extras?.estado,
              }
            : mensaje,
        );
        return { ...item, mensajes };
      }),
    );
  }

  historialParaServidor(id: string): Mensaje[] {
    const conversacion = this.obtener(id);
    if (!conversacion) {
      return [];
    }
    return conversacion.mensajes.filter((mensaje) => mensaje.texto.length > 0 || mensaje.rol === 'usuario');
  }

  fijar(id: string): void {
    this.conversaciones.update((lista) =>
      lista.map((item) =>
        item.id === id ? { ...item, fijada: !item.fijada, actualizada: Date.now() } : item,
      ),
    );
    this.persistir();
  }

  quitar(id: string): void {
    this.conversaciones.update((lista) => lista.filter((item) => item.id !== id));
    this.persistir();
  }

  persistir(): void {
    localStorage.setItem(CLAVE, JSON.stringify(this.conversaciones()));
  }

  private cargar(): Conversacion[] {
    try {
      const crudo = localStorage.getItem(CLAVE);
      if (!crudo) {
        return [];
      }
      const lista = JSON.parse(crudo) as Conversacion[];
      return Array.isArray(lista) ? lista : [];
    } catch {
      return [];
    }
  }
}

function porFecha(a: Conversacion, b: Conversacion): number {
  return b.actualizada - a.actualizada;
}
