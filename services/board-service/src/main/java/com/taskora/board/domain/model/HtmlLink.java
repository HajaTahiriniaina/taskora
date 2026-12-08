package com.taskora.board.domain.model;

/**
 * Élément {@code a[href]} ou {@code img[src]} d'un contenu stocké, dans l'ordre du document
 * (B-ADR-16 point 2) : rendu par l'analyse HTML5 ({@code CommentHtmlPort}), interprété par le
 * domaine.
 *
 * @param image vrai pour {@code img} (URL = {@code src}, libellé = {@code alt} brut, vide s'il est
 *     absent), faux pour {@code a} (URL = {@code href}, libellé = concaténation des nœuds texte
 *     descendants, équivalent de {@code textContent})
 * @param url valeur brute de l'attribut
 * @param label libellé brut
 */
public record HtmlLink(boolean image, String url, String label) {}
