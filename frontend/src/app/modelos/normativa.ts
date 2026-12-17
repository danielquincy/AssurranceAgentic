export interface DocumentoNormativa {
  archivo: string;
  fragmentos: number;
  paginaMaxima: number | null;
  transcripcion: boolean;
}

export interface FragmentoNormativa {
  id: string;
  archivo: string;
  pagina: number | null;
  articulo?: string | null;
  texto: string;
  transcripcion: boolean;
}
