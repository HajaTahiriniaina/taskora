package com.taskora.attachment.application.tx;

import com.taskora.attachment.application.port.out.TransactionalWork;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;

/**
 * Point d'ouverture des transactions d'écriture de T2 : seule classe qui appelle {@link
 * UnitOfWorkPort#inTransaction} sur l'unité de travail de la base (A-ATT-1 point 4). Les services
 * de T2 lui confient des corps de transaction qui n'appellent que des ports de persistance.
 */
public final class WriteTransactions implements UnitOfWorkPort {
  private final UnitOfWorkPort delegate;

  /**
   * Crée le point d'ouverture.
   *
   * @param delegate unité de travail de la base
   */
  public WriteTransactions(UnitOfWorkPort delegate) {
    this.delegate = delegate;
  }

  @Override
  public <T> T inTransaction(TransactionalWork<T> work) {
    return delegate.inTransaction(work);
  }
}
