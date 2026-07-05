/**
 * passwordGenerator — generator password berbasis CSPRNG (crypto.getRandomValues).
 *
 * Anti-pola yang dihindari: Math.random() (tidak aman secara kriptografis) dan
 * modulo bias. Pemilihan karakter pakai rejection sampling agar terdistribusi
 * seragam.
 */

export interface GenOptions {
  length: number;
  lowercase: boolean;
  uppercase: boolean;
  digits: boolean;
  symbols: boolean;
  avoidAmbiguous: boolean; // hindari 0/O, 1/l/I, dst.
}

const SETS = {
  lowercase: 'abcdefghijklmnopqrstuvwxyz',
  uppercase: 'ABCDEFGHIJKLMNOPQRSTUVWXYZ',
  digits: '0123456789',
  symbols: '!@#$%^&*()-_=+[]{};:,.?/',
};
const AMBIGUOUS = new Set('0O1lI|`\'"{}[]()/\\'.split(''));

export const defaultOptions: GenOptions = {
  length: 20, lowercase: true, uppercase: true, digits: true, symbols: true, avoidAmbiguous: true,
};

/** Indeks acak seragam di [0, max) tanpa bias modulo (rejection sampling). */
function uniformIndex(max: number): number {
  const limit = Math.floor(0xffffffff / max) * max;
  const buf = new Uint32Array(1);
  let x: number;
  do { globalThis.crypto.getRandomValues(buf); x = buf[0]; } while (x >= limit);
  return x % max;
}

export function buildPool(opts: GenOptions): string {
  let pool = '';
  if (opts.lowercase) pool += SETS.lowercase;
  if (opts.uppercase) pool += SETS.uppercase;
  if (opts.digits) pool += SETS.digits;
  if (opts.symbols) pool += SETS.symbols;
  if (opts.avoidAmbiguous) pool = [...pool].filter((c) => !AMBIGUOUS.has(c)).join('');
  return pool;
}

export function generatePassword(opts: GenOptions): string {
  const pool = buildPool(opts);
  if (!pool.length) return '';
  const len = Math.max(4, Math.min(128, opts.length));
  // Jamin minimal satu karakter dari tiap set yang dipilih, lalu acak sisanya.
  const required: string[] = [];
  const groups = [
    opts.lowercase && SETS.lowercase, opts.uppercase && SETS.uppercase,
    opts.digits && SETS.digits, opts.symbols && SETS.symbols,
  ].filter(Boolean) as string[];
  const filtered = groups.map((g) =>
    opts.avoidAmbiguous ? [...g].filter((c) => !AMBIGUOUS.has(c)).join('') : g,
  );
  for (const g of filtered) if (g) required.push(g[uniformIndex(g.length)]);

  const out: string[] = [...required];
  for (let i = out.length; i < len; i++) out.push(pool[uniformIndex(pool.length)]);

  // Fisher–Yates dengan CSPRNG agar posisi karakter wajib tidak bisa ditebak.
  for (let i = out.length - 1; i > 0; i--) {
    const j = uniformIndex(i + 1);
    [out[i], out[j]] = [out[j], out[i]];
  }
  return out.join('');
}

/** Estimasi entropi (bit) = length * log2(poolSize). Untuk indikator kekuatan. */
export function entropyBits(opts: GenOptions): number {
  const pool = buildPool(opts).length;
  if (!pool) return 0;
  return Math.round(opts.length * Math.log2(pool));
}

export type StrengthKey = 'weak' | 'fair' | 'strong' | 'veryStrong';

export function strengthKey(bits: number): StrengthKey {
  if (bits < 50) return 'weak';
  if (bits < 75) return 'fair';
  if (bits < 110) return 'strong';
  return 'veryStrong';
}

// ───────────────── mode Passphrase & PIN (Brass Refined) ─────────────────

/** Daftar kata pendek (4–6 huruf) untuk passphrase — mudah diketik & diingat. */
const WORDS = ('acid,acorn,actor,adobe,agent,aisle,alarm,album,alien,alpha,amber,angle,ankle,apple,april,apron,arena,argon,armor,aroma,arrow,aspen,atlas,atom,audio,august,aunt,award,axis,bacon,badge,bagel,baker,bald,bamboo,banjo,barn,basil,basin,batch,beach,bead,beam,bean,bear,beast,belt,bench,berry,bike,birch,bird,bison,blade,blank,blast,blaze,blend,bloom,blush,board,boat,bolt,bonus,book,boot,bloom2,brave,bread,brick,bride,brief,brisk,broad,brook,broom,brush,buddy,budge,bugle,bulb,bulk,bull,bunch,bunny,burst,cabin,cable,cacao,cadet,cake,camel,cameo,camp,canal,candy,canoe,cape,cargo,carol,carve,cedar,cello,chalk,charm,chart,chase,chef,chess,chest,chief,chili,chime,chip,choir,cider,cigar,civic,civil,claim,clamp,clash,clasp,claw,clay,clean,clerk,cliff,climb,cloak,clock,cloth,cloud,clove,coach,coast,cobra,cocoa,coil,coin,colt,comet,coral,cord,cork,corn,couch,cove,crab,craft,crane,crate,cream,creek,crew,crisp,crop,crow,crown,cube,cubic,curve,cycle,daily,dairy,daisy,dance,dawn,dean,decal,decor,deer,delta,denim,depot,derby,desk,dial,diary,digit,dime,diner,dive,dock,dome,donor,dough,dove,draft,drama,dream,dress,drift,drill,drum,dune,dusk,dust,eagle,earth,easel,east,echo,edge,eight,elbow,elder,elite,elk,elm,ember,emery,empty,epoch,equal,essay,evening,event,exact,exam,exit,fable,fabric,facet,fairy,falcon,fancy,fauna,feast,fern,ferry,fiber,field,fifty,fig,filter,final,finch,first,fjord,flag,flame,flash,fleet,flint,float,flock,flora,flour,flute,foam,focus,folio,forge,forum,fossil,fox,frame,fresh,frost,fruit,fudge,fuel,funny,gala,game,gamma,gauge,gecko,gem,genre,giant,gift,glad,glide,globe,glory,glove,gold,golf,goose,gorge,grace,grain,grand,grape,grasp,grass,gravy,green,grid,grill,grove,guard,guest,guide,gulf,habit,half,halo,harbor,hare,harp,hatch,haven,hawk,hazel,heart,hedge,herb,heron,hill,hive,honey,hood,hoof,hook,horn,horse,hotel,house,humor,hurry,husk,hymn,icing,idea,igloo,image,index,indigo,inlet,iris,iron,island,ivory,ivy,jade,jazz,jelly,jewel,jolly,judge,juice,jumbo,junior,kayak,kettle,khaki,kiosk,kite,kiwi,koala,lace,lagoon,lake,lamp,lance,lasso,latch,lava,lawn,layer,leaf,ledge,lemon,lens,level,lever,light,lilac,lily,lime,linen,lion,liver,lodge,loft,logic,lotus,loyal,lunar,lunch,lyric,macro,magic,magma,maize,major,mango,maple,march,marsh,mast,match,matte,mayor,meadow,medal,melon,mesa,metal,meter,micro,mild,mint,minor,mocha,model,moment,month,moon,moose,moral,moss,motel,motor,mound,mount,mouse,mural,music,myth,nacho,navy,nectar,nest,newt,night,noble,north,nova,nurse,nylon,oasis,ocean,octave,olive,onion,opal,opera,orange,orbit,organ,otter,outfit,oval,owl,oxide,ozone,paddle,pagoda,palm,panda,panel,pansy,pants,paper,park,parka,pasta,patch,patio,pause,peach,pearl,pebble,pecan,pedal,penny,peony,pepper,perch,petal,phase,phone,photo,piano,picnic,pilot,pine,pinto,pixel,pizza,plane,plank,plant,plaza,plum,plush,point,polar,polka,pond,poppy,porch,pouch,powder,prairie,press,pride,prime,print,prism,prize,prose,proud,prune,pulse,punch,pupil,puppy,quail,quart,queen,quest,quill,quilt,quota,rabbit,raft,rail,rain,ranch,range,rapid,raven,rayon,realm,reef,relay,relic,rhino,ribbon,rice,ridge,ring,rise,river,roast,robin,rocket,rodeo,roman,roof,rope,rose,rover,royal,ruby,rug,rumor,rural,rust,saddle,safari,sage,salad,salmon,salsa,salt,sand,satin,sauce,sauna,scale,scarf,scene,scoop,scout,scrap,scuba,sedan,seed,shade,shark,shawl,shelf,shell,shore,shrub,sierra,silk,silo,siren,sixty,skate,sketch,skill,slate,sleek,slice,slope,smile,snack,snail,snap,snow,socket,sofa,solar,solid,solo,sonar,sonnet,south,space,spade,spark,spear,spice,spiral,spoke,spoon,sport,spray,spruce,squad,squid,stack,staff,stage,stamp,stand,star,steam,steel,stem,step,stone,stool,storm,story,stove,strap,straw,stream,street,stripe,studio,sugar,suite,summer,sunny,super,surf,swan,sweet,swift,swing,syrup,table,taffy,tango,tank,tapir,taupe,teak,team,tempo,tent,thorn,tidal,tiger,tile,timber,title,toast,token,topaz,torch,total,totem,towel,tower,track,trail,train,tram,treat,trend,tribe,trout,truce,trunk,tulip,tunnel,turbo,tutor,tweed,twin,udder,ultra,umpire,uncle,union,unity,urban,vague,valley,valve,vapor,vault,velvet,venue,verse,vest,video,vigor,villa,vinyl,violet,violin,visa,vista,vivid,vocal,vowel,wagon,walnut,walrus,wasp,watch,water,wave,wharf,wheat,wheel,whisk,widow,width,willow,windy,wing,winter,wire,wish,witty,wolf,wonder,wool,world,woven,wrist,yacht,yard,yarn,yeast,yield,yogurt,young,zebra,zenith,zero,zesty,zinc,zone').split(',');

export const WORD_COUNT = WORDS.length;

/** Passphrase acak: kata dipilih CSPRNG seragam, kapital awal, pemisah "-". */
export function generatePassphrase(count: number, sep = '-'): string {
  const n = Math.max(3, Math.min(10, count));
  const parts: string[] = [];
  for (let i = 0; i < n; i++) {
    const w = WORDS[uniformIndex(WORDS.length)];
    parts.push(w.charAt(0).toUpperCase() + w.slice(1));
  }
  return parts.join(sep);
}

/** Entropi passphrase = count × log2(jumlah kata). */
export function passphraseBits(count: number): number {
  return Math.round(count * Math.log2(WORDS.length));
}

/** PIN numerik acak (CSPRNG, tanpa bias). */
export function generatePin(length: number): string {
  const n = Math.max(4, Math.min(12, length));
  let out = '';
  for (let i = 0; i < n; i++) out += String(uniformIndex(10));
  return out;
}

export function pinBits(length: number): number {
  return Math.round(length * Math.log2(10));
}
