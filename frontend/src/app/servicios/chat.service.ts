import { Injectable } from '@angular/core';
import { Cita, Mensaje } from '../modelos/conversacion';

export interface EventoChat {
  estado?: string;
  texto?: string;
  citas?: Cita[];
}

@Injectable({ providedIn: 'root' })
export class ChatService {
  async transmitir(
    pregunta: string,
    conversacionId: string,
    historial: Mensaje[],
    archivo: string | null,
    alRecibir: (evento: EventoChat) => void,
    signal: AbortSignal,
  ): Promise<void> {
    let acumulado = '';
    const citas: Cita[] = [];
    const respuesta = await fetch('/api/v1/chat/stream', {
      method: 'POST',
      headers: {
        Accept: 'text/event-stream',
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        pregunta,
        conversacionId,
        archivo: archivo || null,
        historial: historial.map((mensaje) => ({ rol: mensaje.rol, texto: mensaje.texto })),
      }),
      signal,
    });
    if (!respuesta.ok || !respuesta.body) {
      alRecibir({ texto: await mensajeDeError(respuesta) });
      return;
    }
    const lector = respuesta.body.getReader();
    const decodificador = new TextDecoder();
    let pendiente = '';
    while (true) {
      const { value, done } = await lector.read();
      if (done) {
        break;
      }
      pendiente += decodificador.decode(value, { stream: true });
      const corte = consumir(pendiente);
      pendiente = corte.resto;
      for (const evento of corte.eventos) {
        if (evento.nombre === 'estado') {
          alRecibir({ estado: evento.datos, texto: acumulado, citas: [...citas] });
        } else if (evento.nombre === 'cita') {
          const cita = parsearCita(evento.datos);
          if (cita) {
            citas.push(cita);
            alRecibir({ texto: acumulado, citas: [...citas] });
          }
        } else if (evento.nombre === 'token' || !evento.nombre) {
          acumulado += evento.datos;
          alRecibir({ texto: acumulado, citas: [...citas], estado: undefined });
        }
      }
    }
    if (pendiente.includes('data:')) {
      const corte = consumir(pendiente + '\n\n');
      for (const evento of corte.eventos) {
        if (evento.nombre === 'token' || !evento.nombre) {
          acumulado += evento.datos;
        }
      }
      alRecibir({ texto: acumulado, citas: [...citas] });
    }
    if (!acumulado) {
      alRecibir({ texto: 'La consulta terminó sin una respuesta.', citas: [...citas] });
    }
  }
}

function consumir(buffer: string): {
  eventos: { nombre: string; datos: string }[];
  resto: string;
} {
  const bloques = buffer.split(/\n\n/);
  const resto = bloques.pop() ?? '';
  const eventos: { nombre: string; datos: string }[] = [];
  for (const bloque of bloques) {
    let nombre = '';
    const datos: string[] = [];
    for (const linea of bloque.split(/\n/)) {
      if (linea.startsWith('event:')) {
        nombre = linea.slice(6).trim();
      } else if (linea.startsWith('data:')) {
        // Spring emite "data:" + token sin espacio separador; no quitar un espacio
        // inicial o se pierden los espacios entre palabras del stream del modelo.
        datos.push(linea.slice(5));
      }
    }
    if (datos.length) {
      eventos.push({ nombre, datos: datos.join('\n') });
    }
  }
  return { eventos, resto };
}

function parsearCita(datos: string): Cita | null {
  try {
    const json = JSON.parse(datos) as Cita;
    if (!json.archivo) {
      return null;
    }
    return json;
  } catch {
    return null;
  }
}

async function mensajeDeError(respuesta: Response): Promise<string> {
  const cuerpo = await respuesta.text();
  try {
    const json = JSON.parse(cuerpo) as { error?: string; message?: string };
    if (json.error && json.error !== 'Bad Request') {
      return json.error;
    }
    if (json.message) {
      return json.message;
    }
  } catch {
    if (cuerpo) {
      return cuerpo;
    }
  }
  if (respuesta.status === 400) {
    return 'La pregunta no fue aceptada. Escríbela de nuevo, sin dejarla vacía.';
  }
  return 'El asistente no pudo responder (código ' + respuesta.status + ').';
}
