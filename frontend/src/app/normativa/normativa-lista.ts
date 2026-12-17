import { Component, inject, OnInit, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { DocumentoNormativa } from '../modelos/normativa';
import { NormativaService } from '../servicios/normativa.service';

@Component({
  selector: 'app-normativa-lista',
  imports: [RouterLink],
  templateUrl: './normativa-lista.html',
})
export class NormativaLista implements OnInit {
  private readonly normativa = inject(NormativaService);
  protected readonly documentos = signal<DocumentoNormativa[]>([]);
  protected readonly error = signal('');
  protected readonly cargando = signal(true);

  async ngOnInit(): Promise<void> {
    try {
      this.documentos.set(await this.normativa.catalogo());
    } catch {
      this.error.set('No se pudo cargar el catálogo de normativa.');
    } finally {
      this.cargando.set(false);
    }
  }

  protected nombre(archivo: string): string {
    const partes = archivo.split('/');
    return partes[partes.length - 1] || archivo;
  }
}
