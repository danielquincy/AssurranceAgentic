export interface Cita {
  archivo: string;
  pagina?: number;
  articulo?: string;
  extracto?: string;
}

export interface Mensaje {
  rol: 'usuario' | 'asistente';
  texto: string;
  citas?: Cita[];
  estado?: string;
}

export interface Conversacion {
  id: string;
  titulo: string;
  fijada: boolean;
  actualizada: number;
  mensajes: Mensaje[];
}

export function tituloDesde(consulta: string): string {
  const sinSignos = consulta
    .replace(/\s+/g, ' ')
    .trim()
    .replace(/^[¿¡]+/, '')
    .replace(/[?¿!¡.]+$/, '')
    .trim();
  const base = sinSignos || consulta.trim();
  const corto = base.length <= 64 ? base : base.slice(0, 64).replace(/\s+\S*$/, '').trim() + '…';
  return corto.charAt(0).toUpperCase() + corto.slice(1);
}
