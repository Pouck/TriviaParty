'use strict';
/*
 * The drawings the Labyrinthe shares between the TV and the phones: the pawns. Each pawn is a small adventurer's object on a
 * round stand in its team's colour, drawn in a 100 x 100 box whose stand sits at the bottom. The same shapes make SVG (TV)
 * and canvas (phone) pictures. Original drawings.
 */
(function (root) {
  const GOLD = '#e8b84b', DARK = '#3a2410', LIGHT = '#fbe7a6', BRONZE = '#a8702c', BONE = '#eee3c4', RED = '#a8321f', STEEL = '#c3c7cc', LEATHER = '#8a5326';
  const disc = (x, y, r) => 'M' + (x - r) + ' ' + y + 'a' + r + ' ' + r + ' 0 1 0 ' + 2 * r + ' 0a' + r + ' ' + r + ' 0 1 0 ' + -2 * r + ' 0Z';
  /* [path, fill, line width] */
  const PAWNS = [
    { name: 'le chapeau d’explorateur', shapes: [
      ['M4 66Q50 88 96 66Q84 56 74 59L68 28Q64 14 52 22Q50 24 48 22Q36 14 32 28L26 59Q16 56 4 66Z', LEATHER, 4],
      ['M28 50Q50 60 72 50L74 60Q50 70 26 60Z', DARK, 0], ['M40 28Q44 34 42 46', 'none', 3]] },
    { name: 'la boussole', shapes: [
      [disc(50, 15, 8), 'none', 5], [disc(50, 52, 32), GOLD, 4], [disc(50, 52, 24), BONE, 3],
      ['M50 30L58 52H42Z', RED, 2], ['M50 74L42 52H58Z', DARK, 2], [disc(50, 52, 4), GOLD, 2]] },
    { name: 'la lampe à huile', shapes: [
      ['M16 50Q20 76 48 76Q70 76 78 58L96 46L72 44Q62 36 44 38Q24 38 16 50Z', GOLD, 4],
      ['M17 52Q2 46 6 36Q14 30 22 40', 'none', 6], ['M36 76H60L66 86H30Z', BRONZE, 3], ['M40 38Q44 28 52 38Z', BRONZE, 3],
      ['M88 44Q78 32 88 14Q90 28 97 32Q100 42 88 44Z', '#ff8c1a', 3], ['M30 54Q46 62 66 52', 'none', 3]] },
    { name: 'le scarabée', shapes: [
      ['M30 40L12 26M28 56L8 58M32 70L18 84M70 40L88 26M72 56L92 58M68 70L82 84', 'none', 5],
      [disc(50, 26, 12), BRONZE, 3], ['M50 32C24 32 24 84 50 86C76 84 76 32 50 32Z', '#1f8a7a', 4],
      ['M50 46V85M29 48Q50 40 71 48', 'none', 3], ['M42 16L36 8M58 16L64 8', 'none', 4]] },
    { name: 'le masque d’or', shapes: [
      ['M50 8L80 20L90 66L72 72L68 44L32 44L28 72L10 66L20 20Z', '#24558f', 4],
      ['M30 30Q50 20 70 30L66 62Q50 84 34 62Z', GOLD, 4], ['M36 42Q42 37 47 43Q42 47 36 42ZM64 42Q58 37 53 43Q58 47 64 42Z', DARK, 0],
      ['M50 46V58M42 66Q50 70 58 66', 'none', 3], ['M46 76H54L53 90H47Z', GOLD, 3], [disc(50, 20, 5), RED, 2]] },
    { name: 'la clé ancienne', shapes: [
      [disc(50, 26, 20), GOLD, 4], [disc(50, 26, 8), DARK, 3], ['M44 45H56V86H44Z', GOLD, 3.5],
      ['M56 62H74V70H64V74H74V84H56Z', GOLD, 3.5], ['M38 45H62V52H38Z', BRONZE, 3]] },
    { name: 'le crâne', shapes: [
      ['M50 10C20 10 12 40 22 56Q26 62 30 63L31 82Q50 92 69 82L70 63Q74 62 78 56C88 40 80 10 50 10Z', BONE, 4],
      [disc(37, 45, 10), DARK, 0], [disc(63, 45, 10), DARK, 0], ['M50 54L44 66H56Z', DARK, 0],
      ['M40 74V85M50 76V87M60 74V85M33 73Q50 79 67 73', 'none', 3], ['M54 12L49 22L57 28', 'none', 3]] },
    { name: 'l’amphore', shapes: [
      ['M38 24C14 22 14 46 32 50M62 24C86 22 86 46 68 50', 'none', 6],
      ['M38 12H62L60 30C82 46 74 74 58 84L62 90H38L42 84C26 74 18 46 40 30Z', '#c1693a', 4],
      ['M34 12H66', 'none', 7], ['M28 52H72M31 64H69', 'none', 3], ['M31 58L37 54L43 62L50 54L57 62L63 54L69 58', 'none', 2.5]] },
    { name: 'la pioche', shapes: [
      ['M45 26H55L58 90H42Z', LEATHER, 3.5], ['M6 46Q24 12 50 12Q76 12 94 46Q70 30 50 32Q30 30 6 46Z', STEEL, 4],
      ['M42 14H58V34H42Z', BRONZE, 3]] },
    { name: 'la botte', shapes: [
      ['M30 10H62L60 52Q62 60 74 63Q90 66 90 78V82H24L26 44Z', LEATHER, 4], ['M24 82H90V90H62L58 86H42L40 90H24Z', DARK, 2],
      ['M29 22H62', 'none', 8], ['M44 34L58 40M58 34L44 40M44 46L57 52M57 46L44 52', 'none', 2.5]] },
    { name: 'la longue-vue', shapes: [
      ['M8 66L40 52L48 68L16 84Z', BRONZE, 4], ['M38 48L66 34L76 56L48 70Z', GOLD, 4], ['M64 28L86 18L98 46L76 58Z', BRONZE, 4],
      ['M86 18Q98 26 98 46', 'none', 7], ['M40 74L30 92M52 68L64 92', 'none', 5]] },
    { name: 'la torche', shapes: [
      ['M40 52H60L54 92H46Z', LEATHER, 3.5], ['M36 46H64L60 58H40Z', BRONZE, 3.5],
      ['M50 2Q76 22 68 38Q66 48 50 48Q34 48 32 38Q28 24 42 18Q40 28 46 30Q40 16 50 2Z', '#ff8c1a', 3.5],
      ['M50 24Q62 34 56 42Q50 48 44 42Q40 36 50 24Z', LIGHT, 0]] }
  ];
  const count = PAWNS.length;
  const pawnIndex = team => ((team % count) + count) % count;
  const colour = team => 'hsl(' + (team * 137.508 + 205) % 360 + ',68%,48%)';
  const pawnName = team => PAWNS[pawnIndex(team)].name;
  const STAND = [['M12 88a38 11 0 1 0 76 0a38 11 0 1 0 -76 0Z', 'team', 4]];

  /** The pawn of a team as SVG, [size] wide, standing with the bottom middle of its stand at (x, y). */
  function pawnSvg(team, x, y, size, stand = true) {
    let out = '<g transform="translate(' + (x - size / 2) + ' ' + (y - size) + ') scale(' + size / 100 + ')" stroke-linejoin="round" stroke-linecap="round">';
    for (const [d, fill, width] of (stand ? STAND : []).concat(PAWNS[pawnIndex(team)].shapes))
      out += '<path d="' + d + '" fill="' + (fill === 'team' ? colour(team) : fill) + '"' + (width ? ' stroke="' + DARK + '" stroke-width="' + width + '"' : '') + '/>';
    return out + '</g>';
  }
  /** The same on a canvas. Draws nothing where paths cannot be made. */
  function pawnCanvas(g, team, x, y, size, stand = true) {
    if (typeof root.Path2D !== 'function') return;
    g.save(); g.translate(x - size / 2, y - size); g.scale(size / 100, size / 100); g.lineJoin = 'round'; g.lineCap = 'round';
    for (const [d, fill, width] of (stand ? STAND : []).concat(PAWNS[pawnIndex(team)].shapes)) {
      const path = new root.Path2D(d);
      if (fill !== 'none') { g.fillStyle = fill === 'team' ? colour(team) : fill; g.fill(path); }
      if (width) { g.strokeStyle = DARK; g.lineWidth = width; g.stroke(path); }
    }
    g.restore();
  }

  const api = { pawnSvg, pawnCanvas, pawnName, colour, count };
  root.TriviaMazeArt = api;
  if (typeof module === 'object' && module.exports) module.exports = api;
}(typeof globalThis === 'object' ? globalThis : this));
