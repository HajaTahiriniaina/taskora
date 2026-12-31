import { Editor } from '@tiptap/core';
import StarterKit from '@tiptap/starter-kit';

// ProseMirror mesure le texte par Range (défilement vers la sélection, après une image d'animation) : sans
// ces mesures, une erreur non gérée faisait parfois échouer toute la suite. Préparation : testing/jsdom.ts.

describe('Éditeur sous jsdom', () => {
  it.each([
    ['dans le texte', '<p>Texte</p>', 3],
    ['après un retour à la ligne', '<p>Texte<br>suite</p>', 7],
  ])('mesure une position %s sans erreur', (_label, content, position) => {
    const editor = new Editor({
      content,
      element: document.createElement('div'),
      extensions: [StarterKit],
    });

    const place = { bottom: 0, left: 0, right: 0, top: 0 };
    expect(editor.view.coordsAtPos(position)).toMatchObject(place);

    editor.destroy();
  });
});
