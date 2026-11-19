import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Order } from '../core/orders-api';
import { Orders } from './orders';

const ORDER: Order = {
  id: 7,
  productId: 1,
  productName: 'Teclado',
  quantity: 2,
  unitPrice: 10.5,
  total: 21,
  status: 'CREATED',
  createdAt: '2026-11-19T10:00:00Z',
};

describe('Orders', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [Orders],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  /** Deja correr todas las promesas pendientes (incluido el submit del formulario) y pinta. */
  async function settle(fixture: ComponentFixture<Orders>) {
    await fixture.whenStable();
    await new Promise((resolve) => setTimeout(resolve));
    fixture.detectChanges();
  }

  async function render(initial: Order[] = []) {
    const fixture = TestBed.createComponent(Orders);
    await settle(fixture);
    http.expectOne('/api/orders').flush(initial);
    await settle(fixture);
    return { fixture, el: fixture.nativeElement as HTMLElement };
  }

  function fill(el: HTMLElement, productId: string, quantity: string) {
    const set = (id: string, value: string) => {
      const input = el.querySelector<HTMLInputElement>(id)!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
    };
    set('#productId', productId);
    set('#quantity', quantity);
  }

  it('muestra las órdenes existentes, las más recientes primero', async () => {
    const { el } = await render([ORDER, { ...ORDER, id: 8, productName: 'Mouse' }]);

    const rows = el.querySelectorAll('tbody tr');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Mouse');
    expect(rows[1].textContent).toContain('Teclado');
  });

  it('muestra un mensaje cuando no hay órdenes', async () => {
    const { el } = await render([]);

    expect(el.textContent).toContain('Todavía no hay órdenes.');
  });

  it('crea una orden con una Idempotency-Key uuid y recarga la lista', async () => {
    const { fixture, el } = await render();
    fill(el, '1', '2');

    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    await settle(fixture);

    const post = http.expectOne((r) => r.method === 'POST');
    expect(post.request.url).toBe('/api/orders');
    expect(post.request.body).toEqual({ productId: 1, quantity: 2 });
    expect(post.request.headers.get('Idempotency-Key')).toMatch(
      /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/,
    );
    post.flush(ORDER);
    await settle(fixture);

    http.expectOne((r) => r.method === 'GET').flush([ORDER]);
    await settle(fixture);
    expect(el.textContent).toContain('Orden #7 creada');
    expect(el.querySelectorAll('tbody tr').length).toBe(1);
  });

  it('muestra el mensaje del servidor y reutiliza la clave al reintentar con los mismos datos', async () => {
    const { fixture, el } = await render();
    fill(el, '1', '2');

    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    await settle(fixture);
    const first = http.expectOne((r) => r.method === 'POST');
    first.flush(
      { success: false, message: 'catalog unavailable' },
      { status: 503, statusText: 'Service Unavailable' },
    );
    await settle(fixture);
    expect(el.querySelector('.alert-error')?.textContent).toContain('catalog unavailable');

    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    await settle(fixture);
    const retry = http.expectOne((r) => r.method === 'POST');
    expect(retry.request.headers.get('Idempotency-Key')).toBe(
      first.request.headers.get('Idempotency-Key'),
    );
    retry.flush(ORDER);
    await settle(fixture);
    http.expectOne((r) => r.method === 'GET').flush([ORDER]);
  });

  it('no envía el formulario si faltan datos', async () => {
    const { fixture, el } = await render();

    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    await settle(fixture);

    http.expectNone((r) => r.method === 'POST');
    expect(el.textContent).toContain('Indica el id del producto.');
  });
});
