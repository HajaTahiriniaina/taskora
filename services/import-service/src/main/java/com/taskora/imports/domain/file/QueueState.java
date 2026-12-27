package com.taskora.imports.domain.file;

import java.util.List;

/**
 * État de la file d'un tableau.
 *
 * @param counts compteurs
 * @param failures premiers échecs par identifiant
 */
public record QueueState(FileCounts counts, List<FileFailure> failures) {}
