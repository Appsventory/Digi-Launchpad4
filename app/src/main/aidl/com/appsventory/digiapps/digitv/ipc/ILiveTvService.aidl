package com.appsventory.digiapps.digitv.ipc;

interface ILiveTvService {
    /** JSON: {"error":String,"channels":[{id,name,logo,group,now,start,end,next}]} */
    String getLiveTv(int limit);
}
