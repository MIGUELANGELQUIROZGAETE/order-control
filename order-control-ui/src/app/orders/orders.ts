import { HttpErrorResponse } from '@angular/common/http';
import { DecimalPipe, DatePipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormField, FormRoot, form, min, required } from '@angular/forms/signals';
import { firstValueFrom } from 'rxjs';
import { Order, OrdersApi, newIdempotencyKey } from '../core/orders-api';

interface OrderModel {
  productId: number | null;
  quantity: number;
}

@Component({
  selector: 'app-orders',
  imports: [FormRoot, FormField, DatePipe, DecimalPipe],
  templateUrl: './orders.html',
})
export class Orders {
  private readonly api = inject(OrdersApi);

  protected readonly orders = signal<Order[]>([]);
  protected readonly loading = signal(true);
  protected readonly listError = signal('');

  protected readonly creating = signal(false);
  protected readonly createError = signal('');
  protected readonly created = signal<Order | null>(null);

  protected readonly model = signal<OrderModel>({ productId: null, quantity: 1 });
  protected readonly orderForm = form(
    this.model,
    (path) => {
      required(path.productId, { message: 'Indica el id del producto.' });
      min(path.quantity, 1, { message: 'La cantidad mínima es 1.' });
    },
    { submission: { action: async () => this.create() } },
  );

  /**
   * Intento de creación que falló (red o 503): si el usuario reintenta con los mismos datos se
   * reutiliza su Idempotency-Key, así un reintento nunca duplica la orden. Con datos distintos
   * o tras un éxito se genera una clave nueva.
   */
  private pending: { key: string; productId: number; quantity: number } | null = null;

  constructor() {
    this.load();
  }

  protected async load(): Promise<void> {
    this.loading.set(true);
    this.listError.set('');
    try {
      const orders = await firstValueFrom(this.api.list());
      this.orders.set([...orders].sort((a, b) => b.id - a.id)); // más recientes primero
    } catch (err) {
      this.listError.set(this.messageOf(err, 'No se pudo cargar la lista de órdenes.'));
    } finally {
      this.loading.set(false);
    }
  }

  private async create(): Promise<void> {
    const { productId, quantity } = this.model();
    if (productId === null) return;

    const reuse = this.pending?.productId === productId && this.pending.quantity === quantity;
    const key = reuse && this.pending ? this.pending.key : newIdempotencyKey();

    this.creating.set(true);
    this.createError.set('');
    this.created.set(null);
    try {
      this.created.set(await firstValueFrom(this.api.create({ productId, quantity }, key)));
      this.pending = null;
      this.model.set({ productId: null, quantity: 1 });
      this.orderForm().reset();
      await this.load();
    } catch (err) {
      this.pending = { key, productId, quantity };
      this.createError.set(this.messageOf(err, 'No se pudo crear la orden.'));
    } finally {
      this.creating.set(false);
    }
  }

  /** order-api responde errores como {"success": false, "message": "..."}. */
  private messageOf(err: unknown, fallback: string): string {
    return (err as HttpErrorResponse).error?.message ?? fallback;
  }
}
