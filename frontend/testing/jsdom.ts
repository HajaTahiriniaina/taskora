// Préparation commune des tests unitaires (setupFiles d'angular.json). jsdom n'a pas de mise en page : il
// répond « aucun rectangle » pour un élément, mais n'a pas ces deux méthodes sur Range, que ProseMirror
// appelle. Même réponse que pour un élément vide. Text n'a ces méthodes dans aucun navigateur : rien pour lui.
Range.prototype.getClientRects ??= () => document.createElement('span').getClientRects();
Range.prototype.getBoundingClientRect ??= () =>
  document.createElement('span').getBoundingClientRect();
