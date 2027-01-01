// Seule API Node utilisée ici : process.env (@types/node n'est pas une dépendance du projet).
declare const process: { env: Record<string, string | undefined> };
