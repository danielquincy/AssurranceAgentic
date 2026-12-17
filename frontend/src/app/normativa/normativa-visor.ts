import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { map } from 'rxjs';
import { NormativaService } from '../servicios/normativa.service';

@Component({
  selector: 'app-normativa-visor',
  imports: [RouterLink],
  templateUrl: './normativa-visor.html',
})
export class NormativaVisor {
  private readonly ruta = inject(ActivatedRoute);
  private readonly normativa = inject(NormativaService);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly params = toSignal(
    this.ruta.queryParamMap.pipe(
      map((p) => ({
        archivo: p.get('archivo') ?? '',
        pagina: Number(p.get('pagina') || 0) || null,
      })),
    ),
    {
      initialValue: {
        archivo: this.ruta.snapshot.queryParamMap.get('archivo') ?? '',
        pagina: Number(this.ruta.snapshot.queryParamMap.get('pagina') || 0) || null,
      },
    },
  );

  protected readonly archivo = computed(() => this.params().archivo);
  protected readonly error = computed(() =>
    this.archivo() ? '' : 'Falta el archivo a mostrar.',
  );
  protected readonly urlOriginal = computed<SafeResourceUrl | null>(() => {
    const archivo = this.archivo();
    if (!archivo) {
      return null;
    }
    return this.sanitizer.bypassSecurityTrustResourceUrl(
      this.normativa.urlArchivo(archivo, this.params().pagina),
    );
  });

  protected nombre(archivo: string): string {
    const partes = archivo.split('/');
    return partes[partes.length - 1] || archivo;
  }
}
