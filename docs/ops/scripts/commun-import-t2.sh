# shellcheck shell=bash
# Textes partagés par go-import-t2.sh et check-import-t2.sh. A charger avec « . ».
# Pourquoi 2 minutes : la passe commencée chez import-service dure 105 s au plus et Symfony ignore ses prises.
# shellcheck disable=SC2034 # lue par les scripts qui chargent ce fichier
CONSIGNE_RETOUR_I2="Pendant 2 minutes après le retour : ne pas relancer la copie des pièces jointes (« Reprendre », « Copier maintenant », « Réessayer »), ne pas cliquer « Laisser sur Trello », ne pas recharger le tableau ; cela vaut aussi pour tout autre onglet ou administrateur."
