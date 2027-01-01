package com.taskora.identity.adapter.in.web;

/** Réponse de connexion : celle du web, ou celle d'une session mobile ({@code refresh: true}). */
public sealed interface LoginResponse permits AuthResponse, SessionResponse {}
