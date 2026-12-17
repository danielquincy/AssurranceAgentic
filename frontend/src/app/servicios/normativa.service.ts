import { Injectable } from '@angular/core';
import { DocumentoNormativa, FragmentoNormativa } from '../modelos/normativa';

@Injectable({ providedIn: 'root' })
export class NormativaService {
  async catalogo(): Promise<DocumentoNormativa[]> {
    const respuesta = await fetch('/api/v1/normativa');
    if (!respuesta.ok) {
      throw new Error('No se pudo cargar el catalogo de normativa.');
    }
    return (await respuesta.json()) as DocumentoNormativa[];
  }

  async fragmentos(archivo: string): Promise<FragmentoNormativa[]> {
    const respuesta = await fetch('/api/v1/normativa/fragmentos?archivo=' + encodeURIComponent(archivo));
    if (!respuesta.ok) {
      throw new Error('No se pudieron cargar los fragmentos.');
    }
    return (await respuesta.json()) as FragmentoNormativa[];
  }

  urlArchivo(archivo: string, pagina?: number | null): string {
    const base = '/api/v1/normativa/archivo?archivo=' + encodeURIComponent(archivo);
    if (pagina && pagina > 0 && archivo.toLowerCase().endsWith('.pdf')) {
      return base + '#page=' + pagina;
    }
    return base;
  }

  async buscar(q: string, archivo?: string | null): Promise<FragmentoNormativa[]> {
    const params = new URLSearchParams({ q });
    if (archivo) {
      params.set('archivo', archivo);
    }
    const respuesta = await fetch('/api/v1/normativa/buscar?' + params.toString());
    if (!respuesta.ok) {
      throw new Error('No se pudo buscar en la normativa.');
    }
    return (await respuesta.json()) as FragmentoNormativa[];
  }
}
