import { defineTranslations } from "@getpaseo/plugin/client";
import { ar } from "./ar";
import { en } from "./en";
import { es } from "./es";
import { fr } from "./fr";
import { ja } from "./ja";
import { ko } from "./ko";
import { ptBR } from "./pt-BR";
import { ru } from "./ru";
import { zhCN } from "./zh-CN";

export const taseoMessages = defineTranslations({
  resources: {
    en,
    "zh-CN": zhCN,
    ja,
    ko,
    es,
    fr,
    "pt-BR": ptBR,
    ru,
    ar,
  },
});

export function isRtlLocale(locale: string | undefined): boolean {
  if (!locale) return false;
  return locale.toLowerCase().startsWith("ar");
}
