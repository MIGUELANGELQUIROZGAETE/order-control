import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { OrdersApi, newIdempotencyKey } from './orders-api';

describe('OrdersApi', () => {
  let api: OrdersApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(OrdersApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lista las órdenes con una ruta relativa', () => {
    api.list().subscribe();

    const req = http.expectOne('/api/orders');
    expect(req.request.method).toBe('GET');
    req.flush([]);
  });

  it('crea la orden enviando el header Idempotency-Key', () => {
    api.create({ productId: 1, quantity: 2 }, 'clave-1').subscribe();

    const req = http.expectOne('/api/orders');
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Idempotency-Key')).toBe('clave-1');
    expect(req.request.body).toEqual({ productId: 1, quantity: 2 });
    req.flush({});
  });

  it('genera claves uuid v4 distintas', () => {
    const a = newIdempotencyKey();
    const b = newIdempotencyKey();

    expect(a).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
    expect(a).not.toBe(b);
  });
});
