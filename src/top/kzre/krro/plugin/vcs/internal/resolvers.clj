(ns top.kzre.krro.plugin.vcs.internal.resolvers
  "资产解析器注册与管理。包含默认解析器、组合逻辑及缓存。
   默认解析器将项目按顶层键分解为独立资产。"
  (:require [top.kzre.krro.plugin.vcs.internal.protocol :as proto]))

(defrecord DefaultAssetResolver []
  proto/IAssetResolver
  (resolve-assets [_ project-data]
    ;; 将 project-data 的每个顶层键作为一个资产，键路径为 [key]
    (into {}
          (map (fn [[k v]] [[k] v]))
          project-data))
  (assemble-project [_ asset-map]
    ;; 从资产 map 重建：将所有路径为 [key] 的资产合并回 map
    (reduce-kv
      (fn [acc [k] v]
        (assoc acc k v))
      {}
      asset-map)))

(defonce resolver-registry (atom []))
(defonce ^:private cached-resolver (atom nil))

(defn register-resolver! [resolver]
  (swap! resolver-registry conj resolver)
  (reset! cached-resolver nil))

(defn- combine-resolvers [resolver-vec]
  (reify proto/IAssetResolver
    (resolve-assets [_ project-data]
      (reduce
        (fn [assets resolver]
          (into {}
                (mapcat
                  (fn [[path data]]
                    (let [sub-assets (proto/resolve-assets resolver data)]
                      (map (fn [[sub-path sub-data]]
                             [(into (vec path) sub-path) sub-data])
                           sub-assets)))
                  assets)))
        {[] project-data}
        resolver-vec))
    (assemble-project [_ asset-map]
      (reduce
        (fn [data resolver]
          (proto/assemble-project resolver data))
        asset-map
        (reverse resolver-vec)))))

(defn resolver
  "返回包含默认解析器及所有已注册解析器的组合解析器。"
  []
  (if-let [cached @cached-resolver]
    cached
    (let [combined (combine-resolvers (vec (cons (->DefaultAssetResolver) @resolver-registry)))]
      (reset! cached-resolver combined)
      combined)))